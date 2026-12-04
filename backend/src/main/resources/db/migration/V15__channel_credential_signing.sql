-- V13: Chu ky HMAC cho webhook san (FR-SIM-01, NFR-SEC-01).
-- signing_secret_enc: bi mat ky HMAC da ma hoa AES-GCM (khoa may chu OISM_WEBHOOK_SIGNING_KEY).
-- NULL = key nay chi can X-Api-Key; khac NULL = webhook bat buoc X-Webhook-Signature + X-Webhook-Timestamp.
-- HMAC can bi mat dang ro de doi chieu nen khong the chi luu ban bam nhu api_key_hash.

ALTER TABLE channel_credential ADD COLUMN signing_secret_enc VARCHAR(512);
