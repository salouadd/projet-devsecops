-- Clé publique d'un téléphone. La clé privée ne quitte jamais l'Android Keystore : chaque virement fait dans l'app
-- mobile est signé après le contrôle biométrique, et la signature est vérifiée ici (CONTRAT.md §4.3).
CREATE TABLE device_keys (
    id          UUID PRIMARY KEY,
    customer_id UUID         NOT NULL,
    public_key  VARCHAR(512) NOT NULL,
    name        VARCHAR(80)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    revoked_at  TIMESTAMPTZ
);
CREATE INDEX idx_device_keys_customer ON device_keys (customer_id);

-- Appareil qui a signé l'ordre ; NULL = ordre non signé (site web)
ALTER TABLE transfers ADD COLUMN signed_device_id UUID REFERENCES device_keys (id);

-- FALSE = plafond des virements non signés pas encore contrôlé : Core Banking n'a donc jamais été appelé.
-- Les ordres existants ont déjà été envoyés.
ALTER TABLE transfers ADD COLUMN limit_checked BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE transfers ALTER COLUMN limit_checked SET DEFAULT FALSE;
