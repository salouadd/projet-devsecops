-- Les coffres contiennent maintenant de l'argent réel : chaque ajout ou retrait est un virement Core Banking entre
-- le compte du client et le compte technique des coffres (CONTRAT.md §5 et §10).

-- Avant cette version, un ajout augmentait le solde du coffre SANS débiter le compte du client. Ces montants ne
-- correspondent à aucun argent : les laisser retirables prendrait l'argent des autres clients. Ils sont conservés
-- pour mémoire dans legacy_balance, et le solde réel repart de zéro. Aucun client ne perd d'argent : son compte
-- n'avait jamais été débité.
ALTER TABLE smart_vaults ADD COLUMN legacy_balance NUMERIC(12, 2) NOT NULL DEFAULT 0.00;
UPDATE smart_vaults SET legacy_balance = current_balance, current_balance = 0.00 WHERE current_balance > 0;

ALTER TABLE vault_lock_intents
    -- Sens de l'opération : LOCK = du compte vers le coffre, UNLOCK = du coffre vers le compte
    ADD COLUMN operation VARCHAR(16) NOT NULL DEFAULT 'LOCK',
    -- Compte bancaire du client débité (LOCK) ou crédité (UNLOCK)
    ADD COLUMN account_number VARCHAR(42),
    ADD COLUMN idempotency_key VARCHAR(128),
    -- Un appel à Core Banking est en cours jusqu'à cette date (jamais deux appels en même temps)
    ADD COLUMN claimed_until TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT chk_intent_operation CHECK (operation IN ('LOCK', 'UNLOCK'));

-- PROCESSING : code SCA accepté, virement demandé à Core Banking, résultat pas encore connu
ALTER TABLE vault_lock_intents DROP CONSTRAINT chk_intent_status;
ALTER TABLE vault_lock_intents
    ADD CONSTRAINT chk_intent_status CHECK (status IN ('PENDING', 'PROCESSING', 'CONFIRMED', 'EXPIRED', 'FAILED'));

-- Une clé d'idempotence ne sert qu'à une seule opération, même avant l'écriture au grand livre
CREATE UNIQUE INDEX uq_vault_intents_user_idempotency
    ON vault_lock_intents (user_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX idx_vault_intents_processing ON vault_lock_intents (claimed_until) WHERE status = 'PROCESSING';

-- Virement Core Banking correspondant ; NULL = écriture d'avant cette version
ALTER TABLE vault_ledger_entries ADD COLUMN core_transfer_id UUID;
