-- 일회용 tripbora_p4_fixture 전용. 애플리케이션 마이그레이션에 포함하지 않는다.
CREATE TABLE p4_fixture_marker (id INT PRIMARY KEY) ENGINE=InnoDB;
INSERT INTO p4_fixture_marker VALUES (1);

CREATE TABLE users (id BIGINT PRIMARY KEY) ENGINE=InnoDB;
CREATE TABLE country_categories (
    id BIGINT PRIMARY KEY, region_name VARCHAR(100) NOT NULL
) ENGINE=InnoDB;
CREATE TABLE destinations (
    id BIGINT PRIMARY KEY, region_id BIGINT NOT NULL, is_public TINYINT NOT NULL,
    FOREIGN KEY (region_id) REFERENCES country_categories (id)
) ENGINE=InnoDB;
CREATE TABLE destination_comments (
    id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL, destination_id BIGINT NOT NULL,
    content TEXT, source_language VARCHAR(10) NOT NULL DEFAULT 'und',
    likes INT NOT NULL DEFAULT 0, deleted TINYINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted_at TIMESTAMP NULL,
    FOREIGN KEY (user_id) REFERENCES users (id),
    FOREIGN KEY (destination_id) REFERENCES destinations (id) ON DELETE CASCADE
) ENGINE=InnoDB;
CREATE TABLE comment_likes (
    user_id BIGINT NOT NULL, comment_id BIGINT NOT NULL,
    created_at TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, comment_id), KEY fk_commentlike_coment (comment_id),
    FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    FOREIGN KEY (comment_id) REFERENCES destination_comments (id) ON DELETE CASCADE
) ENGINE=InnoDB;
CREATE TABLE content_moderations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, target_type VARCHAR(24) NOT NULL,
    target_id BIGINT NOT NULL, target_user_id BIGINT NOT NULL, status VARCHAR(20) NOT NULL,
    reason VARCHAR(500) NOT NULL, admin_note TEXT, created_by BIGINT NOT NULL,
    created_at TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP,
    active_target_type VARCHAR(24) GENERATED ALWAYS AS (IF(status = 'ACTIVE', target_type, NULL)) VIRTUAL,
    active_target_id BIGINT GENERATED ALWAYS AS (IF(status = 'ACTIVE', target_id, NULL)) VIRTUAL,
    UNIQUE KEY uq_content_moderations_active (active_target_type, active_target_id),
    FOREIGN KEY (created_by) REFERENCES users (id),
    FOREIGN KEY (target_user_id) REFERENCES users (id)
) ENGINE=InnoDB;

-- 해당 테스트 연결에서 좋아요 DML이 성공한 후에만 설정하는 변수다.
DELIMITER $$
CREATE TRIGGER p4_counter_failure BEFORE UPDATE ON destination_comments
FOR EACH ROW
BEGIN
    IF COALESCE(@p4_fail_counter, 0) = 1 AND NEW.likes <> OLD.likes THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 1644, MESSAGE_TEXT = 'P4 fixture counter failure';
    END IF;
END$$
DELIMITER ;

GRANT SELECT ON performance_schema.data_lock_waits TO 'tripbora_p4_runner'@'%';
GRANT SELECT ON performance_schema.threads TO 'tripbora_p4_runner'@'%';
