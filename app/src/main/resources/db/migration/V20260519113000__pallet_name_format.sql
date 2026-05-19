INSERT INTO configuration (id, type, value)
VALUES ('PALLETNAMEFORMAT', 'string', '{LETTER}')
ON CONFLICT (id) DO NOTHING;
