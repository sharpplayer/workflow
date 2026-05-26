package uk.co.matchboard.app.service;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.text.similarity.JaroWinklerSimilarity;
import org.springframework.stereotype.Service;
import uk.co.matchboard.app.exception.InvalidConfigException;
import uk.co.matchboard.app.exception.UnknownConfigException;
import uk.co.matchboard.app.functional.Result;
import uk.co.matchboard.app.functional.TryUtils;
import uk.co.matchboard.app.model.config.Config;
import uk.co.matchboard.app.model.config.ConfigResponse;
import uk.co.matchboard.app.model.config.ConfigValuePair;
import uk.co.matchboard.app.model.config.Configs;
import uk.co.matchboard.app.model.config.KeyValuePair;
import uk.co.matchboard.app.model.product.PhaseParamEvaluatorInput;
import uk.co.matchboard.app.model.product.Product;

@Service
public class ConfigurationServiceImpl implements ConfigurationService {

    public static final String CONFIG_RPI = "RPI";
    private static final Pattern RPI_CONFIG_PATTERN = Pattern.compile("^RPI\\((\\d+)\\)$");
    private static final double POSSIBLE_TYPO_THRESHOLD = 0.85;
    private static final double AUTO_MATCH_THRESHOLD = 0.92;

    public static final int INPUT_JOB_CREATE = 1;
    public static final int INPUT_AT_SCHEDULE = 2;
    public static final int INPUT_PHASE_RUN = 3;
    public static final int INPUT_PHASE_COMPLETE = 4;
    public static final List<String> BOOLEANS = Arrays.asList("", "Y", "y", "Yes", "YES", "True",
            "true",
            "T");

    private final DatabaseService databaseService;

    private final JaroWinklerSimilarity similarity = new JaroWinklerSimilarity();

    public ConfigurationServiceImpl(DatabaseService databaseService) {
        this.databaseService = databaseService;
    }

    @Override
    public Result<ConfigResponse> getListConfig(String config, String value, String type) {
        Result<List<KeyValuePair>> roles = Result.of(new ArrayList<>());
        if (config.equals("ROLES")) {
            roles = databaseService.getAllMachines().map(
                    l -> l.stream()
                            .map(machine -> new KeyValuePair(machine.name(), machine.name() + "*"))
                            .collect(Collectors.toCollection(ArrayList::new)));
        }
        return roles.map(list -> new ConfigResponse(
                config,
                Stream.concat(
                        list.stream(),
                        Arrays.stream(value.split(","))
                                .map(v -> new KeyValuePair(v, v))
                ).toList(),
                type
        ));
    }

    @Override
    public Result<ConfigResponse> getConfig(String config) {
        if (config.startsWith(CONFIG_RPI)) {
            return getRpiConfig(config);
        }

        return databaseService.findConfig(config).fold(
                this::convertItem,
                Result::failure,
                () -> Result.failure(new UnknownConfigException(config.toUpperCase())));

    }

    private Result<ConfigResponse> getRpiConfig(String config) {
        Matcher matcher = RPI_CONFIG_PATTERN.matcher(config);
        if (!matcher.matches()) {
            return Result.failure(new InvalidConfigException(
                    "RPI config must be in the format RPI(partParamId)."));
        }

        int partParamId = Integer.parseInt(matcher.group(1));
        return databaseService.findRpis(partParamId)
                .map(rpis -> new ConfigResponse(
                        config,
                        rpis.stream()
                                .map(rpi -> new KeyValuePair(rpi, rpi))
                                .toList(),
                        "string[]"
                ));
    }

    @Override
    public Result<Configs> getConfigs() {
        return databaseService.getConfigs().map(Configs::new);
    }

    @Override
    public Result<Config> createConfig(Config config) {
        Config normalized = normalizeConfig(config);
        return validateConfig(normalized)
                .flatMap(_ -> databaseService.findConfig(normalized.name()).fold(
                        _ -> Result.failure(
                                new InvalidConfigException("Configuration key already exists.")),
                        Result::failure,
                        () -> databaseService.createConfig(normalized)
                ));
    }

    @Override
    public Result<Config> updateConfig(String currentName, Config config) {
        String normalizedCurrentName = normalizeKey(currentName);
        Config normalized = normalizeConfig(config);
        return validateConfig(normalized)
                .flatMap(_ -> databaseService.findConfig(normalizedCurrentName).fold(
                        _ -> validateTargetKey(normalizedCurrentName, normalized)
                                .flatMap(_ -> databaseService.updateConfig(
                                        normalizedCurrentName, normalized)),
                        Result::failure,
                        () -> Result.failure(new UnknownConfigException(normalizedCurrentName))
                ));
    }

    private Result<Boolean> validateTargetKey(String currentName, Config config) {
        if (currentName.equals(config.name())) {
            return Result.of(true);
        }

        return databaseService.findConfig(config.name()).fold(
                _ -> Result.failure(
                        new InvalidConfigException("Configuration key already exists.")),
                Result::failure,
                () -> Result.of(true)
        );
    }

    private static Config normalizeConfig(Config config) {
        return new Config(
                normalizeKey(config.name()),
                config.type() == null ? "" : config.type().trim().toLowerCase(),
                config.value() == null ? "" : config.value().trim()
        );
    }

    private static String normalizeKey(String key) {
        return key == null ? "" : key.trim().toUpperCase();
    }

    private static Result<Boolean> validateConfig(Config config) {
        if (config.name().isBlank()) {
            return Result.failure(new InvalidConfigException("Configuration key is required."));
        }

        return switch (config.type()) {
            case "int" -> validateInteger(config.value());
            case "string" -> Result.of(true);
            case "string[]", "colour[]" -> validateCommaList(config.value());
            default -> Result.failure(new InvalidConfigException(
                    "Configuration type must be int, string, string[] or colour[]."));
        };
    }

    private static Result<Boolean> validateInteger(String value) {
        try {
            Integer.parseInt(value);
            return Result.of(true);
        } catch (NumberFormatException _) {
            return Result.failure(
                    new InvalidConfigException("Configuration value must be an integer."));
        }
    }

    private static Result<Boolean> validateCommaList(String value) {
        if (value.isBlank()) {
            return Result.failure(new InvalidConfigException(
                    "Configuration value must be a comma delimited list."));
        }

        boolean hasBlankItem = Arrays.stream(value.split(",", -1))
                .map(String::trim)
                .anyMatch(String::isBlank);

        return hasBlankItem
                ? Result.failure(new InvalidConfigException(
                "Configuration list values cannot be blank."))
                : Result.of(true);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Result<Map<String, String>> getConfigMap(String config) {
        return getConfig(config).map(resp ->
                ((List<KeyValuePair>) resp.value()).stream()
                        .map(s -> s.value().split("=", 2))
                        .filter(arr -> arr.length == 2)
                        .collect(Collectors.toMap(
                                arr -> arr[0].trim(),
                                arr -> arr[1].trim()
                        )));
    }

    @Override
    public Result<ConfigResponse> getConfigKeyValueList(String config) {
        return getConfigMap(config)
                .map(map -> new ConfigResponse(config, map.entrySet().stream()
                        .map(e -> new KeyValuePair(e.getKey(), e.getValue())).toList(),
                        "string[]"));
    }

    private Result<ConfigResponse> convertItem(Config item) {
        if (item.type().equals("string[]") || item.type().equals("colour[]")) {
            return getListConfig(item.name(), item.value(), item.type());
        }
        if (item.type().equals("string")) {
            return Result.of(new ConfigResponse(item.name(), item.value(), item.type()));
        }
        return Result.failure(new UnknownConfigException(
                item.name().toUpperCase() + " type not supported:" + item.type()));
    }

    @Override
    public ConfigValuePair resolveConfig(PhaseParamEvaluatorInput args) {
        String config = args.paramConfig();
        if (config.startsWith("CHECK(")) {
            ConfigValuePair resolve = resolveConfig(new PhaseParamEvaluatorInput(args.product(),
                    config.substring(6, config.length() - 1), args.input(), args.quantity(),
                    args.pack()));
            return new ConfigValuePair("CHECK(" + resolve.value() + ")", resolve.value());
        } else if (config.startsWith("RANGE(")) {
            String rangeConfig = config.substring(6, config.length() - 1);
            if (isNumberOrRange(rangeConfig)) {
                return new ConfigValuePair("RANGE(" + rangeConfig + ")",
                        isNumber(rangeConfig) ? rangeConfig : null);
            }

            ConfigValuePair resolve = resolveConfig(new PhaseParamEvaluatorInput(args.product(),
                    rangeConfig, args.input(), args.quantity(),
                    args.pack()));
            String resolvedValue = resolve.value();
            return new ConfigValuePair("RANGE(" + resolvedValue + ")",
                    isNumber(resolvedValue) ? resolvedValue : null);
        } else if (config.startsWith("PRODUCT(")) {
            String prop = config.substring(8, config.length() - 1);
            if (prop.equals("format")) {
                if (args.product().width() > args.product().length()) {
                    return new ConfigValuePair(config, "PORTRAIT");
                } else {
                    return new ConfigValuePair(config, "LANDSCAPE");
                }
            }
            return TryUtils.tryCatch(() -> {
                Method accessor = Product.class.getMethod(prop);
                return new ConfigValuePair(config,
                        convertToString(accessor.invoke(args.product())));
            }).fold(i -> i,
                    _ -> new ConfigValuePair(config, getDefaultInput(args.input())));
        } else if (config.equals("RACKS")) {
            return new ConfigValuePair(config,
                    Integer.toString(Math.ceilDiv(args.quantity(), args.product().rackType())));
        } else if (config.equals("PACKSIZE")) {
            return new ConfigValuePair(config,
                    Integer.toString(getPackQuantity(args.quantity(), args.product().packSize(),
                            args.pack())));
        }

        return new ConfigValuePair(config, getDefaultInput(args.input()));
    }

    private static boolean isNumberOrRange(String value) {
        return isNumber(value) || isRange(value);
    }

    private static boolean isNumber(String value) {
        return value != null && value.trim().matches("-?\\d+(\\.\\d+)?");
    }

    private static boolean isRange(String value) {
        return value != null && value.trim().matches("-?\\d+(\\.\\d+)?\\s*-\\s*-?\\d+(\\.\\d+)?");
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private String convertToString(Object value) {
        if (value instanceof List list) {
            return list.stream().collect(Collectors.joining(" → ")).toString();
        } else if (value instanceof Boolean b) {
            return b ? "YES" : "NO";
        }
        return value.toString();
    }

    private int getPackQuantity(int quantity, int packSize, String pack) {
        int newPack = parsePackOrZero(pack);
        return Math.max(0, Math.min(packSize, quantity - (newPack - 1) * packSize));
    }

    private int parsePackOrZero(String pack) {
        if (pack == null || pack.isBlank()) {
            return 0;
        }

        try {
            return Integer.parseInt(pack.trim());
        } catch (NumberFormatException _) {
            return 0;
        }
    }

    @Override
    public boolean hasPossibleTypos(List<String> productMachines, Set<String> machines) {
        if (productMachines == null || productMachines.isEmpty()) {
            return false;
        }

        if (machines == null || machines.isEmpty()) {
            return false;
        }

        for (String raw : productMachines) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            if (machines.contains(raw)) {
                continue;
            }

            double bestScore = 0.0;

            for (String existing : machines) {
                Double score = similarity.apply(raw, existing);
                if (score != null && score > bestScore) {
                    bestScore = score;
                }
            }

            if (bestScore >= POSSIBLE_TYPO_THRESHOLD && bestScore < AUTO_MATCH_THRESHOLD) {
                return true;
            }
        }

        return false;
    }

    private static String getDefaultInput(int input) {
        if (input == INPUT_PHASE_RUN) {
            return "(Input At Phase)";
        } else if (input == INPUT_PHASE_COMPLETE) {
            return "(Input At Phase Complete)";
        } else if (input == INPUT_JOB_CREATE) {
            return "(Input At Job Create)";
        }
        return "(Unexpected Input " + input + ")";
    }

}
