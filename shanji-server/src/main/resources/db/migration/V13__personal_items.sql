-- One independent record per watch, purchase rating, asset or wish. Keep deletion markers.
CREATE TABLE user_personal (
    user_id BIGINT NOT NULL,
    kind VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    item_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload TEXT NOT NULL,
    updated_at BIGINT NOT NULL,
    deleted TINYINT NOT NULL,
    PRIMARY KEY(user_id, kind, item_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
