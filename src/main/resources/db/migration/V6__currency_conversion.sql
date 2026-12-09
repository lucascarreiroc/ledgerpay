-- Currency conversion: exchange rates, the bank's FX position accounts and the converted leg of a transfer.

CREATE TABLE exchange_rates (
    base_currency  VARCHAR(3)     NOT NULL,
    quote_currency VARCHAR(3)     NOT NULL,
    rate           NUMERIC(18, 8) NOT NULL,
    updated_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (base_currency, quote_currency),
    CONSTRAINT chk_rate_positive CHECK (rate > 0),
    CONSTRAINT chk_rate_distinct CHECK (base_currency <> quote_currency)
);

-- Demo quotes. Each direction is quoted separately; the gap between them is the bank's spread.
INSERT INTO exchange_rates (base_currency, quote_currency, rate, updated_at) VALUES
    ('BRL', 'USD', 0.18000000, CURRENT_TIMESTAMP),
    ('USD', 'BRL', 5.45000000, CURRENT_TIMESTAMP),
    ('BRL', 'EUR', 0.16500000, CURRENT_TIMESTAMP),
    ('EUR', 'BRL', 5.95000000, CURRENT_TIMESTAMP),
    ('USD', 'EUR', 0.91000000, CURRENT_TIMESTAMP),
    ('EUR', 'USD', 1.08000000, CURRENT_TIMESTAMP);

-- FX accounts belong to the bank and may go negative, like SYSTEM accounts.
ALTER TABLE accounts DROP CONSTRAINT chk_customer_non_negative;
ALTER TABLE accounts ADD CONSTRAINT chk_customer_non_negative CHECK (type <> 'CUSTOMER' OR balance_minor >= 0);

INSERT INTO accounts (id, owner_id, type, currency, balance_minor, version, created_at) VALUES
    ('00000000-0000-0000-0000-000000000011', NULL, 'FX', 'BRL', 0, 0, CURRENT_TIMESTAMP),
    ('00000000-0000-0000-0000-000000000012', NULL, 'FX', 'USD', 0, 0, CURRENT_TIMESTAMP),
    ('00000000-0000-0000-0000-000000000013', NULL, 'FX', 'EUR', 0, 0, CURRENT_TIMESTAMP);

-- The converted leg; all three are null for same-currency transfers.
ALTER TABLE transfers ADD COLUMN destination_amount_minor BIGINT;
ALTER TABLE transfers ADD COLUMN destination_currency VARCHAR(3);
ALTER TABLE transfers ADD COLUMN exchange_rate NUMERIC(18, 8);
ALTER TABLE transfers ADD CONSTRAINT chk_transfer_conversion CHECK (
    (destination_amount_minor IS NULL AND destination_currency IS NULL AND exchange_rate IS NULL)
    OR (destination_amount_minor > 0 AND destination_currency <> currency AND exchange_rate > 0));
