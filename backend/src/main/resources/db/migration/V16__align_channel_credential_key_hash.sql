-- Đồng bộ tên cột hash của webhook với entity ChannelCredential.
-- Đổi tên cột để giữ nguyên dữ liệu và ràng buộc duy nhất hiện có.
ALTER TABLE channel_credential RENAME COLUMN api_key_hash TO key_hash;

ALTER TABLE channel_credential
    RENAME CONSTRAINT uq_channel_credential_api_key_hash TO uq_channel_credential_key_hash;
