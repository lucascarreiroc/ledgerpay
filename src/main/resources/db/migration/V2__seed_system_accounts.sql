-- Settlement accounts that represent money entering/leaving the system (counterparty of deposits).
INSERT INTO accounts (id, owner_id, type, currency, balance_minor, version, created_at) VALUES
    ('00000000-0000-0000-0000-000000000001', NULL, 'SYSTEM', 'BRL', 0, 0, CURRENT_TIMESTAMP),
    ('00000000-0000-0000-0000-000000000002', NULL, 'SYSTEM', 'USD', 0, 0, CURRENT_TIMESTAMP),
    ('00000000-0000-0000-0000-000000000003', NULL, 'SYSTEM', 'EUR', 0, 0, CURRENT_TIMESTAMP);
