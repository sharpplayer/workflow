package uk.co.matchboard.app.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Map;
import org.junit.jupiter.api.Test;
import uk.co.matchboard.app.functional.Result;
import uk.co.matchboard.app.model.product.Product;
import uk.co.matchboard.app.model.sage.SageProduct;

class ProductServiceImplTest {

    @Test
    void createProductKeepsFreeIssueAndEnabledSeparate() throws Exception {
        ProductServiceImpl service = new ProductServiceImpl(
                null,
                null,
                new ConfigurationServiceImpl(null));
        SageProduct sageProduct = new SageProduct(
                "100-0156",
                "MBI",
                "MR MDF",
                "RICHMOND",
                "SPLIT PROFILE",
                "PORTRAIT",
                "2440x1220",
                "9",
                "101.6",
                "12",
                "TRADE",
                "BEAMSAW(30|0);ANDERSON(15|600)",
                "80",
                "Y",
                "N");

        Method method = ProductServiceImpl.class.getDeclaredMethod(
                "createProduct", SageProduct.class, Map.class);
        method.setAccessible(true);

        @SuppressWarnings("unchecked")
        Result<Product> result = (Result<Product>) method.invoke(
                service,
                sageProduct,
                Map.of("BEAMSAW", "BEAMSAW", "ANDERSON", "ANDERSON"));

        Product product = result.fold(
                value -> value,
                failure -> {
                    throw new AssertionError(failure);
                });

        assertTrue(product.freeIssue());
        assertFalse(product.enabled());
    }
}
