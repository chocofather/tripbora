-- TripBora 개발 DB schema reference
-- 갱신: 2026-10-14 (Asia/Seoul)
-- 기준: Windows DEV Docker MySQL / MySQL 9.2.0 / DB: mydb
-- 추출일: 2026-10-14 (mysqldump --no-data 결과 docs/db/tripbora_schema_latest.sql 기준)
-- 실제 DB에서 읽은 CREATE TABLE 정의를 테이블명 순서대로 기록한다.
-- 실제 DB 117개 테이블 = 정식 스키마 116개 + 개발 DB 수동 백업 테이블 1개(문서 끝 부록에 따로 기록).
-- 트리거, 이벤트, 프로시저/함수, 뷰는 없다(덤프 기준).
-- 데이터 행, 인증정보, DB 변경 실행은 포함하지 않는다.
-- AUTO_INCREMENT: 컬럼 정의의 AUTO_INCREMENT 여부만 기록하고,
--                 테이블 옵션의 현재 sequence 값(AUTO_INCREMENT=N)은 실행 시점 값이므로 기록하지 않는다.
-- COMMENT: 덤프 파일의 한글 COMMENT는 추출·저장 과정에서 인코딩이 깨져 있어 기존 reference의 한글 문구를 유지했다.
--          (깨지지 않은 영문·식별자 부분이 덤프와 같은지 대조함)
-- "비고"는 DB 구조가 아니라 현재 application 코드 사용 여부에 대한 메모다.

--
-- Table structure for table `accommodation_amenities`
--

CREATE TABLE `accommodation_amenities` (
  `accommodation_id` bigint NOT NULL,
  `amenity_id` int NOT NULL,
  PRIMARY KEY (`accommodation_id`,`amenity_id`),
  KEY `amenity_id` (`amenity_id`),
  CONSTRAINT `accommodation_amenities_ibfk_1` FOREIGN KEY (`accommodation_id`) REFERENCES `accommodation_info` (`destination_id`) ON DELETE CASCADE,
  CONSTRAINT `accommodation_amenities_ibfk_2` FOREIGN KEY (`amenity_id`) REFERENCES `amenities` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `accommodation_info`
--

CREATE TABLE `accommodation_info` (
  `destination_id` bigint NOT NULL,
  `checkin_time` varchar(10) DEFAULT NULL,
  `checkout_time` varchar(10) DEFAULT NULL,
  `room_count` int DEFAULT NULL,
  `room_type` varchar(255) DEFAULT NULL,
  `star_rating` decimal(2,1) DEFAULT NULL,
  `breakfast_included` tinyint(1) DEFAULT NULL,
  `parking_available` tinyint(1) DEFAULT NULL,
  `pet_allowed` tinyint(1) DEFAULT NULL,
  `contact_number` varchar(32) DEFAULT NULL,
  `homepage_url` varchar(255) DEFAULT NULL,
  `etc` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`destination_id`),
  CONSTRAINT `fk_accommodation_dest_id` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `accommodation_info_translations`
--

CREATE TABLE `accommodation_info_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `destination_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `room_type` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `etc` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_accommodation_info_translation` (`destination_id`,`language_code`),
  KEY `idx_accommodation_info_translation_lang` (`language_code`,`destination_id`),
  CONSTRAINT `fk_accommodation_info_translation` FOREIGN KEY (`destination_id`) REFERENCES `accommodation_info` (`destination_id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `account_purge_jobs`
--

CREATE TABLE `account_purge_jobs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `status` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
  `db_completed_at` datetime(6) DEFAULT NULL,
  `completed_at` datetime(6) DEFAULT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_account_purge_job_user` (`user_id`),
  KEY `idx_account_purge_job_status` (`status`,`created_at`),
  CONSTRAINT `fk_account_purge_job_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `account_purge_tasks`
--

CREATE TABLE `account_purge_tasks` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `purge_job_id` bigint NOT NULL,
  `task_type` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `provider` varchar(20) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `target_value` varchar(1024) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `status` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
  `attempts` int unsigned NOT NULL DEFAULT '0',
  `next_retry_at` datetime(6) DEFAULT NULL,
  `last_attempt_at` datetime(6) DEFAULT NULL,
  `completed_at` datetime(6) DEFAULT NULL,
  `last_error` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `idx_account_purge_task_job` (`purge_job_id`),
  KEY `idx_account_purge_task_ready` (`status`,`next_retry_at`,`id`),
  CONSTRAINT `fk_account_purge_task_job` FOREIGN KEY (`purge_job_id`) REFERENCES `account_purge_jobs` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `account_recovery_tokens`
--

CREATE TABLE `account_recovery_tokens` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `token_hash` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `used_at` datetime(6) DEFAULT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_account_recovery_token_hash` (`token_hash`),
  KEY `idx_account_recovery_user` (`user_id`,`created_at`),
  KEY `idx_account_recovery_expiry` (`expires_at`),
  CONSTRAINT `fk_account_recovery_token_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `activity_amenities`
--

CREATE TABLE `activity_amenities` (
  `activity_id` bigint NOT NULL,
  `amenity_id` int NOT NULL,
  PRIMARY KEY (`activity_id`,`amenity_id`),
  KEY `amenity_id` (`amenity_id`),
  CONSTRAINT `activity_amenities_ibfk_1` FOREIGN KEY (`activity_id`) REFERENCES `activity_info` (`destination_id`) ON DELETE CASCADE,
  CONSTRAINT `activity_amenities_ibfk_2` FOREIGN KEY (`amenity_id`) REFERENCES `amenities` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `activity_info`
--

CREATE TABLE `activity_info` (
  `destination_id` bigint NOT NULL,
  `opening_hours` varchar(1000) DEFAULT NULL,
  `required_time` varchar(32) DEFAULT NULL,
  `admission_fee` text,
  `age_limit` varchar(32) DEFAULT NULL,
  `reservation` tinyint(1) DEFAULT NULL,
  `equipment_included` tinyint(1) DEFAULT NULL,
  `parking_available` tinyint(1) DEFAULT NULL,
  `contact_number` varchar(255) DEFAULT NULL,
  `homepage_url` varchar(255) DEFAULT NULL,
  `guide` text,
  PRIMARY KEY (`destination_id`),
  CONSTRAINT `fk_activity_dest_id` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `activity_info_translations`
--

CREATE TABLE `activity_info_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `destination_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `opening_hours` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `required_time` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `admission_fee` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `age_limit` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `guide` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_activity_info_translation` (`destination_id`,`language_code`),
  KEY `idx_activity_info_translation_lang` (`language_code`,`destination_id`),
  CONSTRAINT `fk_activity_info_translation` FOREIGN KEY (`destination_id`) REFERENCES `activity_info` (`destination_id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `amenities`
--

CREATE TABLE `amenities` (
  `id` int NOT NULL AUTO_INCREMENT,
  `code` varchar(50) NOT NULL,
  `icon_url` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `code_UNIQUE` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `amenity_destination_types`
--

CREATE TABLE `amenity_destination_types` (
  `amenity_id` int NOT NULL,
  `destination_type` varchar(30) NOT NULL,
  PRIMARY KEY (`amenity_id`,`destination_type`),
  KEY `idx_amenity_destination_types_type` (`destination_type`,`amenity_id`),
  CONSTRAINT `fk_amenity_destination_types_amenity` FOREIGN KEY (`amenity_id`) REFERENCES `amenities` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `amenity_translations`
--

CREATE TABLE `amenity_translations` (
  `id` int NOT NULL AUTO_INCREMENT,
  `amenity_id` int NOT NULL,
  `language_code` varchar(5) NOT NULL,
  `name` varchar(100) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `amenity_id` (`amenity_id`,`language_code`),
  CONSTRAINT `amenity_translations_ibfk_1` FOREIGN KEY (`amenity_id`) REFERENCES `amenities` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `attraction_amenities`
--

CREATE TABLE `attraction_amenities` (
  `attraction_id` bigint NOT NULL,
  `amenity_id` int NOT NULL,
  PRIMARY KEY (`attraction_id`,`amenity_id`),
  KEY `amenity_id` (`amenity_id`),
  CONSTRAINT `attraction_amenities_ibfk_1` FOREIGN KEY (`attraction_id`) REFERENCES `attraction_info` (`destination_id`) ON DELETE CASCADE,
  CONSTRAINT `attraction_amenities_ibfk_2` FOREIGN KEY (`amenity_id`) REFERENCES `amenities` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `attraction_info`
--

CREATE TABLE `attraction_info` (
  `destination_id` bigint NOT NULL,
  `closed_days` varchar(500) DEFAULT NULL,
  `opening_hours` varchar(1000) DEFAULT NULL,
  `admission_fee` text,
  `parking_available` tinyint(1) DEFAULT NULL,
  `contact_number` varchar(255) DEFAULT NULL,
  `homepage_url` varchar(255) DEFAULT NULL,
  `guide` text,
  PRIMARY KEY (`destination_id`),
  CONSTRAINT `fk_attraction_dest_id` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `attraction_info_translations`
--

CREATE TABLE `attraction_info_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `destination_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `closed_days` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `opening_hours` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `admission_fee` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `guide` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_attraction_info_translation` (`destination_id`,`language_code`),
  KEY `idx_attraction_info_translation_locale` (`language_code`,`destination_id`),
  CONSTRAINT `fk_attraction_info_translation` FOREIGN KEY (`destination_id`) REFERENCES `attraction_info` (`destination_id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `blocked_emails`
--

CREATE TABLE `blocked_emails` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `email_hash` char(64) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL COMMENT 'SHA-256(EmailPolicy 정규화 이메일 + 서버 pepper), 원본 미보관',
  `user_id` bigint DEFAULT NULL COMMENT '참고용(익명화 후에도 id는 유지)',
  `sanction_id` bigint DEFAULT NULL,
  `reason` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `created_by` bigint DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `released_at` datetime DEFAULT NULL,
  `released_by` bigint DEFAULT NULL,
  `active_email_hash` char(64) CHARACTER SET ascii COLLATE ascii_general_ci GENERATED ALWAYS AS ((case when (`released_at` is null) then `email_hash` end)) VIRTUAL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_blocked_emails_active` (`active_email_hash`),
  KEY `idx_blocked_emails_sanction` (`sanction_id`),
  KEY `idx_blocked_emails_user` (`user_id`),
  KEY `fk_blocked_emails_admin` (`created_by`),
  KEY `fk_blocked_emails_release` (`released_by`),
  CONSTRAINT `fk_blocked_emails_admin` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_blocked_emails_release` FOREIGN KEY (`released_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_blocked_emails_sanction` FOREIGN KEY (`sanction_id`) REFERENCES `user_sanctions` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_blocked_emails_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `bookmarks`
--

CREATE TABLE `bookmarks` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `user_id` bigint NOT NULL,
  `target_id` bigint NOT NULL,
  `target_type` varchar(20) NOT NULL DEFAULT 'DESTINATION',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_bookmarks_user_type_target` (`user_id`,`target_type`,`target_id`),
  KEY `fk_bookmark_users1_idx` (`user_id`),
  KEY `idx_bookmarks_target` (`target_type`,`target_id`),
  CONSTRAINT `bookmark_user_id` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `categories`
--

CREATE TABLE `categories` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(100) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `name_UNIQUE` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `category_destination_types`
--

CREATE TABLE `category_destination_types` (
  `category_id` bigint NOT NULL,
  `destination_type` varchar(30) NOT NULL,
  PRIMARY KEY (`category_id`,`destination_type`),
  KEY `idx_category_destination_types_type` (`destination_type`,`category_id`),
  CONSTRAINT `fk_category_destination_types_category` FOREIGN KEY (`category_id`) REFERENCES `categories` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `category_translations`
--

CREATE TABLE `category_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `category_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `name` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_category_translation` (`category_id`,`language_code`),
  KEY `idx_category_translation_locale` (`language_code`,`category_id`),
  CONSTRAINT `fk_category_translation_category` FOREIGN KEY (`category_id`) REFERENCES `categories` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `comment_likes`
--

CREATE TABLE `comment_likes` (
  `user_id` bigint NOT NULL,
  `comment_id` bigint NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`user_id`,`comment_id`),
  KEY `fk_commentlike_coment` (`comment_id`),
  CONSTRAINT `fk_commentlike_coment` FOREIGN KEY (`comment_id`) REFERENCES `destination_comments` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_commentlike_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `content_moderations`
--

CREATE TABLE `content_moderations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `target_type` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'POST | COURSE | POST_COMMENT | COURSE_COMMENT | DESTINATION_COMMENT',
  `target_id` bigint NOT NULL,
  `target_user_id` bigint NOT NULL COMMENT '콘텐츠 작성자',
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE(숨김중) | RESTORED',
  `reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `admin_note` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `created_by` bigint NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `restored_at` datetime DEFAULT NULL,
  `restored_by` bigint DEFAULT NULL,
  `restore_reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `active_target_type` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'ACTIVE') then `target_type` end)) VIRTUAL,
  `active_target_id` bigint GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'ACTIVE') then `target_id` end)) VIRTUAL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_content_moderations_active` (`active_target_type`,`active_target_id`),
  KEY `idx_content_moderations_target` (`target_type`,`target_id`,`created_at`),
  KEY `idx_content_moderations_user` (`target_user_id`,`created_at`),
  KEY `idx_content_moderations_status` (`status`,`created_at`,`id`),
  KEY `fk_content_moderations_admin` (`created_by`),
  KEY `fk_content_moderations_restore` (`restored_by`),
  CONSTRAINT `fk_content_moderations_admin` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_content_moderations_restore` FOREIGN KEY (`restored_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_content_moderations_user` FOREIGN KEY (`target_user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `content_translation_cache`
--

CREATE TABLE `content_translation_cache` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `content_type` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `content_id` bigint NOT NULL,
  `source_field` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `target_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_hash` binary(32) NOT NULL,
  `detected_source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `translated_text` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `provider` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'GOOGLE',
  `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `lease_token` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `lease_expires_at` datetime(6) DEFAULT NULL,
  `retry_after` datetime(6) DEFAULT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_content_translation_target` (`content_type`,`content_id`,`source_field`,`target_language`),
  KEY `idx_content_translation_status_retry` (`status`,`retry_after`),
  KEY `idx_content_translation_lease` (`status`,`lease_expires_at`),
  CONSTRAINT `chk_content_translation_status` CHECK ((`status` in (_utf8mb4'PROCESSING',_utf8mb4'READY',_utf8mb4'FAILED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `country_categories`
--

CREATE TABLE `country_categories` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `region_name` varchar(100) NOT NULL,
  `name_en` varchar(100) DEFAULT NULL,
  `icon_path` varchar(255) DEFAULT NULL,
  `code` varchar(20) DEFAULT NULL,
  `parent_id` bigint DEFAULT NULL,
  `depth` int DEFAULT '0',
  `subregion` varchar(50) DEFAULT NULL,
  `is_visible` tinyint DEFAULT '1',
  PRIMARY KEY (`id`),
  KEY `idx_country_categories_parent` (`parent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `country_category_translations`
--

CREATE TABLE `country_category_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `country_category_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `name` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_country_category_translation` (`country_category_id`,`language_code`),
  KEY `idx_country_category_translation_locale` (`language_code`,`country_category_id`),
  CONSTRAINT `fk_country_category_translation_category` FOREIGN KEY (`country_category_id`) REFERENCES `country_categories` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `course_comment_images`
--

CREATE TABLE `course_comment_images` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `comment_id` bigint NOT NULL,
  `image_url` varchar(255) NOT NULL,
  `display_order` int NOT NULL DEFAULT '1',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_course_comment_images_order` (`comment_id`,`display_order`),
  CONSTRAINT `fk_course_comment_images_comment` FOREIGN KEY (`comment_id`) REFERENCES `course_comments` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_course_comment_images_order` CHECK ((`display_order` between 1 and 3))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `course_comment_likes`
--

CREATE TABLE `course_comment_likes` (
  `user_id` bigint NOT NULL,
  `comment_id` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`user_id`,`comment_id`),
  KEY `fk_comment_likes_comment` (`comment_id`),
  CONSTRAINT `fk_comment_likes_comment` FOREIGN KEY (`comment_id`) REFERENCES `course_comments` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_comment_likes_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `course_comments`
--

CREATE TABLE `course_comments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `parent_comment_id` bigint DEFAULT NULL,
  `reply_to_comment_id` bigint DEFAULT NULL,
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'und',
  `likes` int DEFAULT '0',
  `deleted` tinyint(1) DEFAULT '0',
  `create_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted_at` datetime DEFAULT NULL,
  `user_id` bigint NOT NULL,
  `course_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_course_comments_user` (`user_id`),
  KEY `fk_course_comments_course` (`course_id`),
  KEY `idx_course_comments_parent` (`parent_comment_id`),
  KEY `idx_course_comments_reply_to` (`reply_to_comment_id`),
  CONSTRAINT `fk_course_comments_course` FOREIGN KEY (`course_id`) REFERENCES `courses` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_course_comments_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `course_destinations`
--

CREATE TABLE `course_destinations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `visit_order` int NOT NULL DEFAULT '1',
  `course_id` bigint NOT NULL,
  `destination_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_course_destination_course1_idx` (`course_id`),
  KEY `fk_course_destination_destinations1_idx` (`destination_id`),
  CONSTRAINT `fk_coursedestinations_course` FOREIGN KEY (`course_id`) REFERENCES `courses` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_coursedestinations_destinations` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `course_images`
-- 비고: 현재 코드 사용처 확인되지 않음 (model/CourseImage 클래스만 있고 Mapper·Service 사용 없음)
--

CREATE TABLE `course_images` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `course_id` bigint NOT NULL,
  `image_url` varchar(255) NOT NULL,
  `uploaded_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted` tinyint(1) DEFAULT '0',
  `deleted_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_course_images_course` (`course_id`),
  CONSTRAINT `fk_course_images_course` FOREIGN KEY (`course_id`) REFERENCES `courses` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `courses`
--

CREATE TABLE `courses` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `title` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `title_source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'und',
  `content` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `content_source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'und',
  `views` int NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted_at` timestamp NULL DEFAULT NULL,
  `deleted` tinyint DEFAULT '0',
  `country_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_courses_user` (`user_id`),
  KEY `idx_courses_country_id` (`country_id`),
  CONSTRAINT `fk_courses_country` FOREIGN KEY (`country_id`) REFERENCES `country_categories` (`id`),
  CONSTRAINT `fk_courses_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `destination_categories`
--

CREATE TABLE `destination_categories` (
  `category_id` bigint NOT NULL,
  `destination_id` bigint NOT NULL,
  `is_main` tinyint(1) NOT NULL DEFAULT '0' COMMENT '여행지 대표 카테고리 여부',
  `main_destination_id` bigint GENERATED ALWAYS AS ((case when (`is_main` = 1) then `destination_id` end)) VIRTUAL,
  PRIMARY KEY (`category_id`,`destination_id`),
  UNIQUE KEY `uq_destination_categories_main_destination` (`main_destination_id`),
  KEY `fk_destination_category_category1_idx` (`category_id`),
  KEY `fk_destination_category_destinations1_idx` (`destination_id`),
  CONSTRAINT `fk_destinationcategories_categories` FOREIGN KEY (`category_id`) REFERENCES `categories` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_destinationcategories_destinations` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_destination_categories_is_main` CHECK ((`is_main` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `destination_comment_images`
--

CREATE TABLE `destination_comment_images` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `comment_id` bigint NOT NULL,
  `image_url` varchar(255) NOT NULL,
  `display_order` int NOT NULL DEFAULT '1',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_destination_comment_images_order` (`comment_id`,`display_order`),
  KEY `idx_destination_comment_images_comment` (`comment_id`),
  CONSTRAINT `fk_destination_comment_images_comment` FOREIGN KEY (`comment_id`) REFERENCES `destination_comments` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_destination_comment_images_order` CHECK ((`display_order` between 1 and 3))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `destination_comments`
--

CREATE TABLE `destination_comments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `parent_comment_id` bigint DEFAULT NULL,
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'und',
  `likes` int NOT NULL DEFAULT '0',
  `deleted` tinyint NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted_at` timestamp NULL DEFAULT NULL,
  `user_id` bigint DEFAULT NULL,
  `destination_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_destinations_comment_users1_idx` (`user_id`),
  KEY `fk_destinations_comment_destinations1_idx` (`destination_id`),
  KEY `fk_destinations_comment_parent_idx` (`parent_comment_id`),
  CONSTRAINT `fk_destinationcomments_destination` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_destinationcomments_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `destination_image_sources`
--

CREATE TABLE `destination_image_sources` (
  `destination_image_id` bigint NOT NULL,
  `source_name` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `external_content_id` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `source_title` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `author_text` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `common_source_url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `work_page_url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `legacy_source_url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `original_image_url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `license_type` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `license_name` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `license_version` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `license_detail` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `license_url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `attribution_text` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `source_credit` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `custom_attribution` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `credit_links` json DEFAULT NULL,
  `license_evidence_url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `license_evidence_detail` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `license_evidence_revision_id` bigint unsigned DEFAULT NULL,
  `license_conditions` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `license_restrictions` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `attribution_required` tinyint(1) DEFAULT NULL,
  `changes_required` tinyint(1) DEFAULT NULL,
  `share_alike_required` tinyint(1) DEFAULT NULL,
  `content_modified` tinyint(1) DEFAULT NULL,
  `license_checked_at` datetime DEFAULT NULL,
  `wikidata_qid` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `commons_file_title` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  PRIMARY KEY (`destination_image_id`),
  CONSTRAINT `fk_image_sources_image` FOREIGN KEY (`destination_image_id`) REFERENCES `destination_images` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `destination_images`
--

CREATE TABLE `destination_images` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `image_url` varchar(255) NOT NULL,
  `source_type` varchar(30) NOT NULL DEFAULT 'ADMIN_UPLOAD' COMMENT '이미지 유입 경로: ADMIN_UPLOAD, KTO_PHOTO_GALLERY, KTO_TOURAPI, PUBLIC_KOGL, USER_UPLOAD',
  `source_name` varchar(100) DEFAULT NULL COMMENT '사진 제공기관명 (예: 한국관광공사)',
  `external_content_id` varchar(100) DEFAULT NULL COMMENT '외부 API 콘텐츠 식별자 (예: galContentId)',
  `source_title` varchar(255) DEFAULT NULL COMMENT '외부 원본 사진 제목',
  `photographer` varchar(100) DEFAULT NULL COMMENT '촬영자/저작자',
  `license_type` varchar(50) DEFAULT NULL COMMENT '라이선스 유형 (예: KOGL_TYPE_1)',
  `license_detail` varchar(255) DEFAULT NULL COMMENT 'Creative Commons·별도 이용허락·기타 라이선스의 세부 이용조건',
  `source_url` varchar(1000) DEFAULT NULL COMMENT '이미지 출처/저작물 상세 페이지 URL',
  `source_image_url` varchar(1000) DEFAULT NULL COMMENT '외부 API가 제공한 원본 웹 이미지 URL',
  `license_checked_at` datetime DEFAULT NULL COMMENT '해당 라이선스 조건을 확인한 시각',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `is_main` tinyint NOT NULL DEFAULT '0',
  `is_slide` tinyint NOT NULL DEFAULT '0',
  `order_index` int NOT NULL DEFAULT '1',
  `destination_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_destinations_images_destinations1_idx` (`destination_id`),
  CONSTRAINT `fk_destinationimages_destination` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `destination_translation_sources`
--

CREATE TABLE `destination_translation_sources` (
  `destination_translation_id` bigint NOT NULL,
  `wikidata_qid` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `source_title` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `source_url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `source_revision_id` bigint unsigned NOT NULL,
  `source_language` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `source_variant` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `license_name` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `license_url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `attribution_text` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `original_content_sha256` binary(32) NOT NULL,
  `content_modified` tinyint(1) NOT NULL DEFAULT '0',
  `source_checked_at` datetime NOT NULL,
  PRIMARY KEY (`destination_translation_id`),
  CONSTRAINT `fk_translation_sources_translation` FOREIGN KEY (`destination_translation_id`) REFERENCES `destination_translations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `destination_translations`
--

CREATE TABLE `destination_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `language_code` varchar(10) NOT NULL,
  `name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `description` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `destination_id` bigint NOT NULL,
  `short_description` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `unique_destination_language` (`language_code`,`destination_id`),
  KEY `fk_destination_translations_destinations_idx` (`destination_id`),
  CONSTRAINT `fk_destinationtranslations_destination` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `destination_view_daily`
--

CREATE TABLE `destination_view_daily` (
  `destination_id` bigint NOT NULL,
  `view_date` date NOT NULL COMMENT '조회 날짜 (Asia/Seoul 기준, 애플리케이션이 전달)',
  `view_count` int unsigned NOT NULL DEFAULT '0',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`destination_id`,`view_date`),
  KEY `idx_destination_view_daily_date` (`view_date`),
  CONSTRAINT `fk_destination_view_daily_destination` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `destinations`
--

CREATE TABLE `destinations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `latitude` decimal(10,8) DEFAULT NULL,
  `longitude` decimal(11,8) DEFAULT NULL,
  `google_place_id` varchar(255) DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `views` int NOT NULL DEFAULT '0',
  `season` enum('SPRING','SUMMER','FALL','WINTER','ALL_SEASONS') NOT NULL,
  `user_id` bigint NOT NULL,
  `region_id` bigint NOT NULL,
  `type` varchar(32) NOT NULL DEFAULT 'ATTRACTION',
  `source_type` varchar(30) NOT NULL DEFAULT 'ADMIN' COMMENT '등록 출처: ADMIN, KTO_TOURAPI',
  `external_content_id` varchar(100) DEFAULT NULL COMMENT 'TourAPI contentId',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_destinations_source_content` (`source_type`,`external_content_id`),
  KEY `fk_destinations_users1_idx` (`user_id`),
  KEY `fk_destinations_country_category2_idx` (`region_id`),
  CONSTRAINT `fk_destinations_region` FOREIGN KEY (`region_id`) REFERENCES `country_categories` (`id`),
  CONSTRAINT `fk_destinations_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `diaries`
-- 비고: 한 권의 생김새는 서로 다른 두 축으로 나눠 저장한다. cover_style 은 표지 디자인, notebook_type 은 속지(제본) 타입이다.
--       CLASSIC = 일반 노트, SPIRAL = 스프링 노트. 기본값은 CLASSIC 이다.
--       허용 값은 코드의 DiaryNotebookType 이 관리하며, 그 밖의 값은 저장되지 않는다.
--

CREATE TABLE `diaries` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `title` varchar(150) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `start_date` date NOT NULL,
  `end_date` date NOT NULL,
  `cover_image_url` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `cover_style` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'DEFAULT',
  `notebook_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'CLASSIC',
  `pin_hash` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_diaries_user` (`user_id`,`start_date`,`id`),
  CONSTRAINT `fk_diaries_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_diaries_period` CHECK ((`end_date` >= `start_date`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_cover_design_elements`
--

CREATE TABLE `diary_cover_design_elements` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `design_id` bigint NOT NULL,
  `element_type` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `text_content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `image_url` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `library_photo_asset_id` bigint DEFAULT NULL,
  `style_type` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `color_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `photo_style` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_font` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_color` varchar(7) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `position_x` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `position_y` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `width` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `height` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `rotation` decimal(6,2) NOT NULL DEFAULT '0.00',
  `z_index` int NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_diary_cover_design_elements_design` (`design_id`,`z_index`,`id`),
  KEY `idx_diary_cover_design_elements_library_asset` (`library_photo_asset_id`),
  CONSTRAINT `fk_dcde_library_photo_asset` FOREIGN KEY (`library_photo_asset_id`) REFERENCES `diary_cover_library_photo_assets` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_diary_cover_design_elements_design` FOREIGN KEY (`design_id`) REFERENCES `diary_cover_designs` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_dcde_library_asset_usage` CHECK (((`library_photo_asset_id` is null) or ((`element_type` = _utf8mb4'PHOTO') and (`image_url` is null)))),
  CONSTRAINT `chk_diary_cover_design_elements_payload` CHECK ((((`element_type` = _utf8mb4'PHOTO') and (`text_content` is null) and (`style_type` is null) and (((`image_url` is not null) and (`library_photo_asset_id` is null)) or ((`image_url` is null) and (`library_photo_asset_id` is not null)) or ((`image_url` is null) and (`library_photo_asset_id` is null)))) or ((`element_type` = _utf8mb4'STICKER') and (`image_url` is not null) and (`library_photo_asset_id` is null) and (`text_content` is null) and (`style_type` is null)) or ((`element_type` = _utf8mb4'NOTE') and (`text_content` is not null) and (`image_url` is null) and (`library_photo_asset_id` is null) and (`style_type` is not null)) or ((`element_type` = _utf8mb4'TEXT') and (`text_content` is not null) and (`image_url` is null) and (`library_photo_asset_id` is null) and (`style_type` is null)))),
  CONSTRAINT `chk_diary_cover_design_elements_position` CHECK (((`position_x` between -(0.5) and 1.5) and (`position_y` between -(0.5) and 1.5))),
  CONSTRAINT `chk_diary_cover_design_elements_rotation` CHECK ((`rotation` between -(360) and 360)),
  CONSTRAINT `chk_diary_cover_design_elements_size` CHECK (((`width` > 0) and (`width` <= 1) and (`height` > 0) and (`height` <= 1))),
  CONSTRAINT `chk_diary_cover_design_elements_type` CHECK ((`element_type` in (_utf8mb4'PHOTO',_utf8mb4'STICKER',_utf8mb4'NOTE',_utf8mb4'TEXT'))),
  CONSTRAINT `chk_diary_cover_design_elements_z_index` CHECK ((`z_index` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_cover_designs`
--

CREATE TABLE `diary_cover_designs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `source_library_item_id` bigint DEFAULT NULL,
  `name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `base_cover_style` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'DEFAULT',
  `background_color` varchar(7) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_diary_cover_designs_user` (`user_id`,`updated_at`,`id`),
  KEY `idx_diary_cover_designs_source_library` (`source_library_item_id`),
  CONSTRAINT `fk_diary_cover_designs_source_library` FOREIGN KEY (`source_library_item_id`) REFERENCES `diary_cover_library_items` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_diary_cover_designs_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_cover_elements`
--

CREATE TABLE `diary_cover_elements` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `cover_id` bigint NOT NULL,
  `element_type` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `text_content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `image_url` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `library_photo_asset_id` bigint DEFAULT NULL,
  `style_type` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `color_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `photo_style` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_font` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_color` varchar(7) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `position_x` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `position_y` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `width` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `height` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `rotation` decimal(6,2) NOT NULL DEFAULT '0.00',
  `z_index` int NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_diary_cover_elements_cover` (`cover_id`,`z_index`,`id`),
  KEY `idx_diary_cover_elements_library_asset` (`library_photo_asset_id`),
  CONSTRAINT `fk_dce_library_photo_asset` FOREIGN KEY (`library_photo_asset_id`) REFERENCES `diary_cover_library_photo_assets` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_diary_cover_elements_cover` FOREIGN KEY (`cover_id`) REFERENCES `diary_covers` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_dce_library_asset_usage` CHECK (((`library_photo_asset_id` is null) or ((`element_type` = _utf8mb4'PHOTO') and (`image_url` is null)))),
  CONSTRAINT `chk_diary_cover_elements_payload` CHECK ((((`element_type` = _utf8mb4'PHOTO') and (`text_content` is null) and (`style_type` is null) and (((`image_url` is not null) and (`library_photo_asset_id` is null)) or ((`image_url` is null) and (`library_photo_asset_id` is not null)) or ((`image_url` is null) and (`library_photo_asset_id` is null)))) or ((`element_type` = _utf8mb4'STICKER') and (`image_url` is not null) and (`library_photo_asset_id` is null) and (`text_content` is null) and (`style_type` is null)) or ((`element_type` = _utf8mb4'NOTE') and (`text_content` is not null) and (`image_url` is null) and (`library_photo_asset_id` is null) and (`style_type` is not null)) or ((`element_type` = _utf8mb4'TEXT') and (`text_content` is not null) and (`image_url` is null) and (`library_photo_asset_id` is null) and (`style_type` is null)))),
  CONSTRAINT `chk_diary_cover_elements_position` CHECK (((`position_x` between -(0.5) and 1.5) and (`position_y` between -(0.5) and 1.5))),
  CONSTRAINT `chk_diary_cover_elements_rotation` CHECK ((`rotation` between -(360) and 360)),
  CONSTRAINT `chk_diary_cover_elements_size` CHECK (((`width` > 0) and (`width` <= 1) and (`height` > 0) and (`height` <= 1))),
  CONSTRAINT `chk_diary_cover_elements_type` CHECK ((`element_type` in (_utf8mb4'PHOTO',_utf8mb4'STICKER',_utf8mb4'NOTE',_utf8mb4'TEXT'))),
  CONSTRAINT `chk_diary_cover_elements_z_index` CHECK ((`z_index` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_cover_library_downloads`
--

CREATE TABLE `diary_cover_library_downloads` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `library_item_id` bigint NOT NULL,
  `downloader_user_id` bigint DEFAULT NULL,
  `first_downloaded_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_dcld_item_downloader` (`library_item_id`,`downloader_user_id`),
  KEY `idx_dcld_item_first` (`library_item_id`,`first_downloaded_at`,`id`),
  KEY `idx_dcld_downloader` (`downloader_user_id`,`first_downloaded_at` DESC,`id`),
  CONSTRAINT `fk_dcld_downloader` FOREIGN KEY (`downloader_user_id`) REFERENCES `users` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_dcld_library_item` FOREIGN KEY (`library_item_id`) REFERENCES `diary_cover_library_items` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_cover_library_elements`
--

CREATE TABLE `diary_cover_library_elements` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `library_item_id` bigint NOT NULL,
  `snapshot_version` int unsigned NOT NULL DEFAULT '1',
  `element_type` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `text_content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `image_url` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `style_type` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `color_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `photo_style` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_font` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_color` varchar(7) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `photo_share_mode` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `photo_asset_id` bigint DEFAULT NULL,
  `position_x` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `position_y` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `width` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `height` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `rotation` decimal(6,2) NOT NULL DEFAULT '0.00',
  `z_index` int NOT NULL DEFAULT '0',
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `idx_dcle_item_version_order` (`library_item_id`,`snapshot_version`,`z_index`,`id`),
  KEY `idx_dcle_photo_asset` (`library_item_id`,`photo_asset_id`),
  CONSTRAINT `fk_dcle_library_item` FOREIGN KEY (`library_item_id`) REFERENCES `diary_cover_library_items` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_dcle_photo_asset` FOREIGN KEY (`library_item_id`, `photo_asset_id`) REFERENCES `diary_cover_library_photo_assets` (`library_item_id`, `id`) ON DELETE RESTRICT,
  CONSTRAINT `chk_dcle_payload` CHECK ((((`element_type` = _utf8mb4'PHOTO') and (`text_content` is null) and (`image_url` is null) and (`style_type` is null) and (`color_type` is null) and (`photo_style` is not null) and (`photo_style` in (_utf8mb4'FULL',_utf8mb4'POLAROID')) and (`text_font` is null) and (`text_color` is null) and (`photo_share_mode` is not null) and (((`photo_share_mode` = _utf8mb4'EXCLUDED') and (`photo_asset_id` is null)) or ((`photo_share_mode` = _utf8mb4'INCLUDED') and (`photo_asset_id` is not null)))) or ((`element_type` = _utf8mb4'STICKER') and (`image_url` is not null) and (`text_content` is null) and (`style_type` is null) and (`color_type` is null) and (`photo_style` is null) and (`text_font` is null) and (`text_color` is null) and (`photo_share_mode` is null) and (`photo_asset_id` is null)) or ((`element_type` = _utf8mb4'NOTE') and (`text_content` is not null) and (`image_url` is null) and (`style_type` is not null) and (`photo_style` is null) and (`text_font` is null) and (`text_color` is null) and (`photo_share_mode` is null) and (`photo_asset_id` is null)) or ((`element_type` = _utf8mb4'TEXT') and (`text_content` is not null) and (`image_url` is null) and (`style_type` is null) and (`color_type` is null) and (`photo_style` is null) and (`photo_share_mode` is null) and (`photo_asset_id` is null)))),
  CONSTRAINT `chk_dcle_position` CHECK (((`position_x` between -(0.5) and 1.5) and (`position_y` between -(0.5) and 1.5))),
  CONSTRAINT `chk_dcle_rotation` CHECK ((`rotation` between -(360) and 360)),
  CONSTRAINT `chk_dcle_size` CHECK (((`width` > 0) and (`width` <= 1) and (`height` > 0) and (`height` <= 1))),
  CONSTRAINT `chk_dcle_snapshot_version` CHECK ((`snapshot_version` >= 1)),
  CONSTRAINT `chk_dcle_type` CHECK ((`element_type` in (_utf8mb4'PHOTO',_utf8mb4'STICKER',_utf8mb4'NOTE',_utf8mb4'TEXT'))),
  CONSTRAINT `chk_dcle_z_index` CHECK ((`z_index` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_cover_library_items`
--

CREATE TABLE `diary_cover_library_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `creator_user_id` bigint DEFAULT NULL,
  `creator_display_name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `source_cover_design_id` bigint DEFAULT NULL,
  `title` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `description` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `base_cover_style` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'DEFAULT',
  `background_color` varchar(7) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'PUBLISHED',
  `download_count` bigint unsigned NOT NULL DEFAULT '0',
  `snapshot_version` int unsigned NOT NULL DEFAULT '1',
  `published_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `withdrawn_at` timestamp(6) NULL DEFAULT NULL,
  `deleted_at` timestamp(6) NULL DEFAULT NULL,
  `blocked_at` timestamp(6) NULL DEFAULT NULL,
  `blocked_reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `idx_dcli_latest` (`status`,`published_at` DESC,`id` DESC),
  KEY `idx_dcli_popular` (`status`,`download_count` DESC,`published_at` DESC,`id` DESC),
  KEY `idx_dcli_creator` (`creator_user_id`,`status`,`updated_at` DESC,`id` DESC),
  KEY `idx_dcli_source_design` (`source_cover_design_id`),
  CONSTRAINT `fk_dcli_creator_user` FOREIGN KEY (`creator_user_id`) REFERENCES `users` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_dcli_source_design` FOREIGN KEY (`source_cover_design_id`) REFERENCES `diary_cover_designs` (`id`) ON DELETE SET NULL,
  CONSTRAINT `chk_dcli_creator_display_name` CHECK ((char_length(trim(`creator_display_name`)) > 0)),
  CONSTRAINT `chk_dcli_snapshot_version` CHECK ((`snapshot_version` >= 1)),
  CONSTRAINT `chk_dcli_status` CHECK ((`status` in (_utf8mb4'PUBLISHED',_utf8mb4'WITHDRAWN',_utf8mb4'DELETED',_utf8mb4'BLOCKED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_cover_library_moderation_actions`
--

CREATE TABLE `diary_cover_library_moderation_actions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `report_id` bigint NOT NULL,
  `library_item_id` bigint NOT NULL,
  `photo_asset_id` bigint DEFAULT NULL,
  `action_type` varchar(30) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `previous_status` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `resulting_status` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `admin_note` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `action_by_user_id` bigint DEFAULT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `idx_dclma_report_item_created` (`report_id`,`library_item_id`,`created_at`,`id`),
  KEY `idx_dclma_item_created` (`library_item_id`,`created_at`,`id`),
  KEY `idx_dclma_item_photo` (`library_item_id`,`photo_asset_id`),
  KEY `idx_dclma_photo_created` (`photo_asset_id`,`created_at`,`id`),
  KEY `idx_dclma_admin_created` (`action_by_user_id`,`created_at`,`id`),
  CONSTRAINT `fk_dclma_admin` FOREIGN KEY (`action_by_user_id`) REFERENCES `users` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_dclma_photo_asset` FOREIGN KEY (`library_item_id`, `photo_asset_id`) REFERENCES `diary_cover_library_photo_assets` (`library_item_id`, `id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_dclma_report_item` FOREIGN KEY (`report_id`, `library_item_id`) REFERENCES `diary_cover_library_reports` (`id`, `library_item_id`) ON DELETE RESTRICT,
  CONSTRAINT `chk_dclma_reason` CHECK ((char_length(trim(`reason`)) > 0)),
  CONSTRAINT `chk_dclma_transition` CHECK ((((`action_type` = _utf8mb4'BLOCK_ITEM') and (`photo_asset_id` is null) and (`previous_status` in (_utf8mb4'PUBLISHED',_utf8mb4'WITHDRAWN')) and (`resulting_status` = _utf8mb4'BLOCKED')) or ((`action_type` = _utf8mb4'RESTORE_ITEM') and (`photo_asset_id` is null) and (`previous_status` = _utf8mb4'BLOCKED') and (`resulting_status` in (_utf8mb4'PUBLISHED',_utf8mb4'WITHDRAWN'))) or ((`action_type` = _utf8mb4'BLOCK_PHOTO') and (`photo_asset_id` is not null) and (`previous_status` = _utf8mb4'ACTIVE') and (`resulting_status` = _utf8mb4'BLOCKED')) or ((`action_type` = _utf8mb4'RESTORE_PHOTO') and (`photo_asset_id` is not null) and (`previous_status` = _utf8mb4'BLOCKED') and (`resulting_status` = _utf8mb4'ACTIVE'))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_cover_library_photo_assets`
--

CREATE TABLE `diary_cover_library_photo_assets` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `library_item_id` bigint NOT NULL,
  `original_uploader_user_id` bigint DEFAULT NULL,
  `original_uploader_display_name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `snapshot_version` int unsigned NOT NULL DEFAULT '1',
  `storage_key` varchar(500) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `content_type` varchar(100) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `file_size` bigint unsigned NOT NULL,
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'ACTIVE',
  `rights_confirmed_at` timestamp(6) NOT NULL,
  `rights_terms_version` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `blocked_at` timestamp(6) NULL DEFAULT NULL,
  `blocked_reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `retired_at` timestamp(6) NULL DEFAULT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_dclpa_storage_key` (`storage_key`),
  UNIQUE KEY `uq_dclpa_item_asset` (`library_item_id`,`id`),
  KEY `idx_dclpa_item_version` (`library_item_id`,`snapshot_version`,`id`),
  KEY `idx_dclpa_uploader` (`original_uploader_user_id`,`created_at`,`id`),
  CONSTRAINT `fk_dclpa_library_item` FOREIGN KEY (`library_item_id`) REFERENCES `diary_cover_library_items` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_dclpa_uploader` FOREIGN KEY (`original_uploader_user_id`) REFERENCES `users` (`id`) ON DELETE SET NULL,
  CONSTRAINT `chk_dclpa_file_size` CHECK ((`file_size` > 0)),
  CONSTRAINT `chk_dclpa_rights_terms_version` CHECK ((char_length(trim(`rights_terms_version`)) > 0)),
  CONSTRAINT `chk_dclpa_snapshot_version` CHECK ((`snapshot_version` >= 1)),
  CONSTRAINT `chk_dclpa_status` CHECK ((`status` in (_utf8mb4'ACTIVE',_utf8mb4'BLOCKED'))),
  CONSTRAINT `chk_dclpa_uploader_display_name` CHECK ((char_length(trim(`original_uploader_display_name`)) > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_cover_library_reports`
--

CREATE TABLE `diary_cover_library_reports` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `library_item_id` bigint NOT NULL,
  `reported_snapshot_version` int unsigned NOT NULL,
  `photo_asset_id` bigint DEFAULT NULL,
  `reporter_user_id` bigint DEFAULT NULL,
  `reason_code` varchar(30) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `description` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `status` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
  `resolution_action` varchar(30) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `processed_by_user_id` bigint DEFAULT NULL,
  `processed_at` timestamp(6) NULL DEFAULT NULL,
  `admin_note` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `target_photo_asset_key` bigint GENERATED ALWAYS AS (coalesce(`photo_asset_id`,0)) STORED,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_dclr_id_item` (`id`,`library_item_id`),
  UNIQUE KEY `uq_dclr_reporter_target` (`reporter_user_id`,`library_item_id`,`reported_snapshot_version`,`target_photo_asset_key`),
  KEY `idx_dclr_status_created` (`status`,`created_at`,`id`),
  KEY `idx_dclr_item_created` (`library_item_id`,`created_at`,`id`),
  KEY `idx_dclr_item_snapshot_created` (`library_item_id`,`reported_snapshot_version`,`created_at`,`id`),
  KEY `idx_dclr_item_photo` (`library_item_id`,`photo_asset_id`),
  KEY `idx_dclr_photo_created` (`photo_asset_id`,`created_at`,`id`),
  KEY `idx_dclr_processor` (`processed_by_user_id`,`processed_at`,`id`),
  CONSTRAINT `fk_dclr_library_item` FOREIGN KEY (`library_item_id`) REFERENCES `diary_cover_library_items` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_dclr_photo_asset` FOREIGN KEY (`library_item_id`, `photo_asset_id`) REFERENCES `diary_cover_library_photo_assets` (`library_item_id`, `id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_dclr_processor` FOREIGN KEY (`processed_by_user_id`) REFERENCES `users` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_dclr_reporter` FOREIGN KEY (`reporter_user_id`) REFERENCES `users` (`id`) ON DELETE SET NULL,
  CONSTRAINT `chk_dclr_description` CHECK ((((`description` is null) or (char_length(trim(`description`)) > 0)) and ((`reason_code` <> _utf8mb4'OTHER') or ((`description` is not null) and (char_length(trim(`description`)) > 0))))),
  CONSTRAINT `chk_dclr_processing_state` CHECK ((((`status` = _utf8mb4'PENDING') and (`processed_at` is null) and (`resolution_action` is null)) or ((`status` = _utf8mb4'RESOLVED') and (`processed_at` is not null) and (`resolution_action` is not null) and (`resolution_action` in (_utf8mb4'NO_ACTION',_utf8mb4'ITEM_BLOCKED',_utf8mb4'PHOTO_BLOCKED',_utf8mb4'ITEM_AND_PHOTO_BLOCKED'))) or ((`status` = _utf8mb4'REJECTED') and (`processed_at` is not null) and (`resolution_action` is not null) and (`resolution_action` = _utf8mb4'NO_ACTION')))),
  CONSTRAINT `chk_dclr_reason_code` CHECK ((`reason_code` in (_utf8mb4'COPYRIGHT',_utf8mb4'PORTRAIT_PRIVACY',_utf8mb4'INAPPROPRIATE',_utf8mb4'SPAM',_utf8mb4'OTHER'))),
  CONSTRAINT `chk_dclr_reported_snapshot_version` CHECK ((`reported_snapshot_version` >= 1)),
  CONSTRAINT `chk_dclr_resolution_action` CHECK (((`resolution_action` is null) or (`resolution_action` in (_utf8mb4'NO_ACTION',_utf8mb4'ITEM_BLOCKED',_utf8mb4'PHOTO_BLOCKED',_utf8mb4'ITEM_AND_PHOTO_BLOCKED')))),
  CONSTRAINT `chk_dclr_status` CHECK ((`status` in (_utf8mb4'PENDING',_utf8mb4'RESOLVED',_utf8mb4'REJECTED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_covers`
--

CREATE TABLE `diary_covers` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `diary_id` bigint NOT NULL,
  `base_cover_style` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'DEFAULT',
  `background_color` varchar(7) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_diary_covers_diary` (`diary_id`),
  CONSTRAINT `fk_diary_covers_diary` FOREIGN KEY (`diary_id`) REFERENCES `diaries` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_elements`
-- 비고: color_type 은 NOTE 전용 색상 코드다 (현재 IVORY / PINK / SAGE / SKY). style_type 은 모양, color_type 은 색으로 축을 나눈다.
--       허용 목록은 둘 다 resources/json/diary_notes.json 이 관리하고, payload CHECK 는 color_type 을 보지 않는다.
--       새로 붙이는 NOTE 의 기본 색상은 IVORY 다.
--       이미 저장된 color_type = NULL 행은 하위 호환을 위해 IVORY 로 읽는다.
--

CREATE TABLE `diary_elements` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `page_id` bigint NOT NULL,
  `element_type` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `text_content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `image_url` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `style_type` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `color_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `photo_style` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_font` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_color` varchar(7) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `position_x` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `position_y` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `width` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `height` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `rotation` decimal(6,2) NOT NULL DEFAULT '0.00',
  `z_index` int NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_diary_elements_page` (`page_id`,`z_index`,`id`),
  CONSTRAINT `fk_diary_elements_page` FOREIGN KEY (`page_id`) REFERENCES `diary_pages` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_diary_elements_payload` CHECK ((((`element_type` = _utf8mb4'TEXT') and (`text_content` is not null) and (`image_url` is null) and (`style_type` is null)) or ((`element_type` in (_utf8mb4'PHOTO',_utf8mb4'STICKER')) and (`image_url` is not null) and (`text_content` is null) and (`style_type` is null)) or ((`element_type` = _utf8mb4'NOTE') and (`text_content` is not null) and (`image_url` is null) and (`style_type` is not null)))),
  CONSTRAINT `chk_diary_elements_position` CHECK (((`position_x` between -(0.5) and 1.5) and (`position_y` between -(0.5) and 1.5))),
  CONSTRAINT `chk_diary_elements_rotation` CHECK ((`rotation` between -(360) and 360)),
  CONSTRAINT `chk_diary_elements_size` CHECK (((`width` > 0) and (`width` <= 1) and (`height` > 0) and (`height` <= 1))),
  CONSTRAINT `chk_diary_elements_type` CHECK ((`element_type` in (_utf8mb4'TEXT',_utf8mb4'PHOTO',_utf8mb4'STICKER',_utf8mb4'NOTE'))),
  CONSTRAINT `chk_diary_elements_z_index` CHECK ((`z_index` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_pages`
--

CREATE TABLE `diary_pages` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `diary_id` bigint NOT NULL,
  `page_date` date NOT NULL,
  `page_order` int NOT NULL,
  `background_type` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'PLAIN',
  `paper_color` varchar(7) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `page_header` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `page_header_font` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'DEFAULT',
  `page_header_bold` tinyint(1) NOT NULL DEFAULT '0',
  `content` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_diary_pages_order` (`diary_id`,`page_order`),
  KEY `idx_diary_pages_date` (`diary_id`,`page_date`,`page_order`),
  CONSTRAINT `fk_diary_pages_diary` FOREIGN KEY (`diary_id`) REFERENCES `diaries` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_diary_pages_order` CHECK ((`page_order` >= 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `diary_sticker_categories`
--

CREATE TABLE `diary_sticker_categories` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `code` varchar(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `display_order` int NOT NULL DEFAULT '1',
  `is_visible` tinyint(1) NOT NULL DEFAULT '1',
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_diary_sticker_categories_code` (`code`),
  UNIQUE KEY `uk_diary_sticker_categories_name` (`name`),
  KEY `idx_diary_sticker_categories_display` (`is_visible`,`display_order`,`id`),
  CONSTRAINT `chk_diary_sticker_categories_display_order` CHECK ((`display_order` >= 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `diary_stickers`
--

CREATE TABLE `diary_stickers` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `catalog_key` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `name` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `category_id` bigint NOT NULL,
  `image_url` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `sticker_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `access_tier` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'FREE',
  `is_visible` tinyint(1) NOT NULL DEFAULT '1',
  `display_order` int NOT NULL DEFAULT '1',
  `collection_code` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default',
  `tape_style` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NORMAL',
  `repeat_left_url` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `repeat_center_url` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `repeat_right_url` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_diary_stickers_catalog_key` (`catalog_key`),
  UNIQUE KEY `uk_diary_stickers_image_url` (`image_url`),
  KEY `idx_diary_stickers_picker` (`category_id`,`is_visible`,`display_order`,`id`),
  CONSTRAINT `fk_diary_stickers_category` FOREIGN KEY (`category_id`) REFERENCES `diary_sticker_categories` (`id`),
  CONSTRAINT `chk_diary_stickers_access_tier` CHECK ((`access_tier` in (_utf8mb4'FREE',_utf8mb4'PREMIUM'))),
  CONSTRAINT `chk_diary_stickers_display_order` CHECK ((`display_order` >= 1)),
  CONSTRAINT `chk_diary_stickers_repeat_urls` CHECK ((((`repeat_left_url` is null) and (`repeat_center_url` is null) and (`repeat_right_url` is null)) or ((`repeat_left_url` is not null) and (`repeat_center_url` is not null) and (`repeat_right_url` is not null)))),
  CONSTRAINT `chk_diary_stickers_tape_style` CHECK ((`tape_style` in (_utf8mb4'NORMAL',_utf8mb4'TRANSLUCENT',_utf8mb4'CLEAR'))),
  CONSTRAINT `chk_diary_stickers_type` CHECK ((`sticker_type` in (_utf8mb4'NORMAL',_utf8mb4'MASKING_TAPE')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `event_translations`
--

CREATE TABLE `event_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `event_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `title` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `description` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `poster_img` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_event_translation` (`event_id`,`language_code`),
  KEY `idx_event_translation_locale` (`language_code`,`event_id`),
  CONSTRAINT `fk_event_translation` FOREIGN KEY (`event_id`) REFERENCES `events` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `events`
--

CREATE TABLE `events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `title` varchar(255) NOT NULL,
  `description` text NOT NULL,
  `event_img` varchar(255) DEFAULT NULL,
  `poster_img` varchar(255) DEFAULT NULL,
  `event_type` varchar(20) NOT NULL DEFAULT 'INFOGRAPHIC',
  `start_date` date NOT NULL,
  `end_date` date NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `is_slide` tinyint NOT NULL DEFAULT '0',
  `user_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_event_users1_idx` (`user_id`),
  CONSTRAINT `fk_events_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `faq_categories`
--

CREATE TABLE `faq_categories` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `category_name` varchar(100) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `category_name_UNIQUE` (`category_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `faq_category_translations`
--

CREATE TABLE `faq_category_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `faq_category_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `category_name` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_faq_category_translation` (`faq_category_id`,`language_code`),
  KEY `idx_faq_category_translation_locale` (`language_code`,`faq_category_id`),
  CONSTRAINT `fk_faq_category_translation` FOREIGN KEY (`faq_category_id`) REFERENCES `faq_categories` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `faq_translations`
--

CREATE TABLE `faq_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `faq_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `question` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `answer` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_faq_translation` (`faq_id`,`language_code`),
  KEY `idx_faq_translation_locale` (`language_code`,`faq_id`),
  CONSTRAINT `fk_faq_translation` FOREIGN KEY (`faq_id`) REFERENCES `faqs` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `faqs`
--

CREATE TABLE `faqs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `question` varchar(255) NOT NULL,
  `answer` text NOT NULL,
  `order_index` bigint NOT NULL DEFAULT '1',
  `is_visible` tinyint NOT NULL DEFAULT '1',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `category_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_faqs_faq_categoryies1_idx` (`category_id`),
  KEY `fk_faqs_users1_idx` (`user_id`),
  CONSTRAINT `fk_faqs_faqcategory` FOREIGN KEY (`category_id`) REFERENCES `faq_categories` (`id`),
  CONSTRAINT `fk_faqs_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `festival_info`
--

CREATE TABLE `festival_info` (
  `info_id` bigint NOT NULL,
  `event_place` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '행사 장소',
  `address` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '행사 주소',
  `play_time` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '행사/공연 시간',
  `use_time` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci COMMENT '이용요금',
  `sponsor1` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '주최',
  `sponsor1_tel` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '주최 연락처',
  `sponsor2` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '주관',
  `sponsor2_tel` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '주관 연락처',
  `contact_tel` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '대표 문의 연락처',
  `homepage_url` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '행사 공식 홈페이지',
  `source_type` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'ADMIN' COMMENT '등록 출처: ADMIN, KTO_TOURAPI',
  `external_content_id` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'TourAPI contentId',
  `event_year` smallint NOT NULL COMMENT '개최 시작 연도 = YEAR(MIN(info_periods.start_date))',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`info_id`),
  UNIQUE KEY `uq_festival_info_source_content_year` (`source_type`,`external_content_id`,`event_year`),
  CONSTRAINT `fk_festival_info_travel_info` FOREIGN KEY (`info_id`) REFERENCES `travel_info` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_festival_info_event_year` CHECK ((`event_year` between 1900 and 2999))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `festival_info_translations`
--

CREATE TABLE `festival_info_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `info_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `event_place` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `address` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `play_time` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `use_time` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `sponsor1` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `sponsor2` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_festival_info_translation` (`info_id`,`language_code`),
  KEY `idx_festival_info_translation_locale` (`language_code`,`info_id`),
  CONSTRAINT `fk_festival_info_translation` FOREIGN KEY (`info_id`) REFERENCES `festival_info` (`info_id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `google_translation_daily_usage`
--

CREATE TABLE `google_translation_daily_usage` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `usage_date` date NOT NULL,
  `subject_type` varchar(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `user_id` bigint DEFAULT NULL,
  `ip_hash` binary(32) DEFAULT NULL,
  `used_characters` bigint unsigned NOT NULL DEFAULT '0',
  `provider_calls` bigint unsigned NOT NULL DEFAULT '0',
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_google_translation_daily_user` (`usage_date`,`subject_type`,`user_id`),
  UNIQUE KEY `uq_google_translation_daily_ip` (`usage_date`,`subject_type`,`ip_hash`),
  KEY `idx_google_translation_daily_user` (`user_id`),
  CONSTRAINT `fk_google_translation_daily_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_google_translation_daily_subject` CHECK ((((`subject_type` = _utf8mb4'USER') and (`user_id` is not null) and (`ip_hash` is null)) or ((`subject_type` = _utf8mb4'IP') and (`user_id` is null) and (`ip_hash` is not null)))),
  CONSTRAINT `chk_google_translation_daily_subject_type` CHECK ((`subject_type` in (_utf8mb4'USER',_utf8mb4'IP')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `google_translation_monthly_usage`
--

CREATE TABLE `google_translation_monthly_usage` (
  `month_key` char(7) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `used_characters` bigint unsigned NOT NULL DEFAULT '0',
  `provider_calls` bigint unsigned NOT NULL DEFAULT '0',
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`month_key`),
  CONSTRAINT `chk_google_translation_month_key` CHECK (regexp_like(`month_key`,_utf8mb4'^[0-9]{4}-(0[1-9]|1[0-2])$'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `info_categories`
--

CREATE TABLE `info_categories` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(100) NOT NULL,
  `content_type` varchar(20) NOT NULL DEFAULT 'GENERAL',
  `display_order` int NOT NULL DEFAULT '1',
  `is_visible` tinyint(1) NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_info_categories_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `info_category_translations`
--

CREATE TABLE `info_category_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `info_category_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `name` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_info_category_translation` (`info_category_id`,`language_code`),
  KEY `idx_info_category_translation_locale` (`language_code`,`info_category_id`),
  CONSTRAINT `fk_info_category_translation` FOREIGN KEY (`info_category_id`) REFERENCES `info_categories` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `info_images`
--

CREATE TABLE `info_images` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `image_url` varchar(255) NOT NULL,
  `source_type` varchar(30) NOT NULL DEFAULT 'ADMIN_UPLOAD' COMMENT '이미지 유입 경로: ADMIN_UPLOAD, KTO_TOURAPI',
  `source_name` varchar(100) DEFAULT NULL COMMENT '이미지 제공기관명 (예: 한국관광공사)',
  `external_content_id` varchar(100) DEFAULT NULL COMMENT '외부 API 콘텐츠 식별자 (예: TourAPI contentId)',
  `source_title` varchar(255) DEFAULT NULL COMMENT '외부 원본 콘텐츠 또는 이미지 식별용 제목',
  `license_type` varchar(50) DEFAULT NULL COMMENT '라이선스 유형 (예: KOGL_TYPE_1, KOGL_TYPE_3)',
  `source_image_url` varchar(1000) DEFAULT NULL COMMENT '외부 API가 제공한 원본 웹 이미지 URL',
  `license_checked_at` datetime DEFAULT NULL COMMENT '해당 라이선스 조건을 확인한 시각',
  `is_main` tinyint(1) NOT NULL DEFAULT '0',
  `is_thumbnail` tinyint(1) NOT NULL DEFAULT '0',
  `order_index` int NOT NULL DEFAULT '1',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `info_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_info_image_travle_info1_idx` (`info_id`),
  CONSTRAINT `fk_infoimages_info` FOREIGN KEY (`info_id`) REFERENCES `travel_info` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `info_periods`
--

CREATE TABLE `info_periods` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `start_date` date NOT NULL,
  `end_date` date NOT NULL,
  `info_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_festical_periods_travle_info1_idx` (`info_id`),
  CONSTRAINT `fk_festivalperiods_info` FOREIGN KEY (`info_id`) REFERENCES `travel_info` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `inquiries`
--

CREATE TABLE `inquiries` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `subject` varchar(255) NOT NULL,
  `content` text NOT NULL,
  `status` varchar(50) NOT NULL DEFAULT 'PENDING',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `user_id` bigint NOT NULL,
  `inquiry_type` varchar(30) NOT NULL DEFAULT 'OTHER',
  PRIMARY KEY (`id`),
  KEY `fk_inquiry_users1_idx` (`user_id`),
  KEY `idx_inquiries_user_created` (`user_id`,`created_at`,`id`),
  KEY `idx_inquiries_status_created` (`status`,`created_at`,`id`),
  CONSTRAINT `fk_inquiries_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `inquiry_answers`
--

CREATE TABLE `inquiry_answers` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `content` text NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `inquiry_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_inquiry_answers_inquiry_id` (`inquiry_id`),
  KEY `fk_inquiry_answer_inquiry1_idx` (`inquiry_id`),
  KEY `fk_inquiry_answer_users1_idx` (`user_id`),
  CONSTRAINT `fk_inquiryanswers_inquiry` FOREIGN KEY (`inquiry_id`) REFERENCES `inquiries` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_inquiryanswers_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `notice_translations`
--

CREATE TABLE `notice_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `notice_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `title` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `content` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_notice_translation` (`notice_id`,`language_code`),
  KEY `idx_notice_translation_locale` (`language_code`,`notice_id`),
  CONSTRAINT `fk_notice_translation` FOREIGN KEY (`notice_id`) REFERENCES `notices` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `notices`
--

CREATE TABLE `notices` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `title` varchar(255) NOT NULL,
  `content` mediumtext NOT NULL,
  `is_pinned` tinyint NOT NULL DEFAULT '0',
  `views` int NOT NULL DEFAULT '0',
  `user_id` bigint NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_notices_public_order` (`is_pinned`,`created_at`,`id`),
  KEY `idx_notices_user_id` (`user_id`),
  CONSTRAINT `fk_notices_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `policy_translations`
--

CREATE TABLE `policy_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `policy_version_id` bigint NOT NULL,
  `locale` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `title` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `content` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_policy_translation` (`policy_version_id`,`locale`),
  KEY `idx_policy_translation_locale` (`locale`),
  CONSTRAINT `fk_policy_translation_version` FOREIGN KEY (`policy_version_id`) REFERENCES `policy_versions` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_policy_translation_locale` CHECK ((`locale` in (_utf8mb4'ko',_utf8mb4'en',_utf8mb4'ja',_utf8mb4'zh-CN',_utf8mb4'zh-TW')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `policy_versions`
--

CREATE TABLE `policy_versions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `policy_type` varchar(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `version` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `requires_consent` tinyint(1) NOT NULL DEFAULT '1',
  `is_required` tinyint(1) NOT NULL DEFAULT '0',
  `requires_reconsent` tinyint(1) NOT NULL DEFAULT '0',
  `effective_at` datetime(6) NOT NULL,
  `published_at` datetime(6) DEFAULT NULL,
  `is_active` tinyint(1) NOT NULL DEFAULT '0',
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_policy_version` (`policy_type`,`version`),
  KEY `idx_policy_active` (`policy_type`,`is_active`,`effective_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `post_comment_images`
--

CREATE TABLE `post_comment_images` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `comment_id` bigint NOT NULL,
  `image_url` varchar(255) NOT NULL,
  `display_order` int NOT NULL DEFAULT '1',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_post_comment_images_order` (`comment_id`,`display_order`),
  CONSTRAINT `fk_post_comment_images_comment` FOREIGN KEY (`comment_id`) REFERENCES `post_comments` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_post_comment_images_order` CHECK ((`display_order` between 1 and 3))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `post_comment_likes`
--

CREATE TABLE `post_comment_likes` (
  `user_id` bigint NOT NULL,
  `comment_id` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`user_id`,`comment_id`),
  KEY `fk_post_comment_likes_comment` (`comment_id`),
  CONSTRAINT `fk_post_comment_likes_comment` FOREIGN KEY (`comment_id`) REFERENCES `post_comments` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_post_comment_likes_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `post_comments`
--

CREATE TABLE `post_comments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'und',
  `post_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `parent_comment_id` bigint DEFAULT NULL,
  `reply_to_comment_id` bigint DEFAULT NULL,
  `likes` int NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted_at` timestamp NULL DEFAULT NULL,
  `deleted` tinyint DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `fk_post_comment_user_post1_idx` (`post_id`),
  KEY `fk_post_comment_users1_idx` (`user_id`),
  KEY `fk_comment_parent_idx` (`parent_comment_id`),
  KEY `idx_post_comments_reply_to` (`reply_to_comment_id`),
  CONSTRAINT `fk_postcomments_post` FOREIGN KEY (`post_id`) REFERENCES `user_posts` (`id`),
  CONSTRAINT `fk_postcomments_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `post_images`
--

CREATE TABLE `post_images` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `image_url` varchar(255) NOT NULL,
  `deleted` tinyint(1) DEFAULT '0',
  `uploaded_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted_at` datetime DEFAULT NULL,
  `post_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_post_image_user_post1_idx` (`post_id`),
  CONSTRAINT `fk_postimages_post` FOREIGN KEY (`post_id`) REFERENCES `user_posts` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `region_tag_map`
--

CREATE TABLE `region_tag_map` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `category_id` bigint NOT NULL,
  `tag_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_regiontagmap_category` (`category_id`),
  KEY `fk_regiontagmap_tag` (`tag_id`),
  CONSTRAINT `fk_regiontagmap_category` FOREIGN KEY (`category_id`) REFERENCES `country_categories` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_regiontagmap_tag` FOREIGN KEY (`tag_id`) REFERENCES `region_tags` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `region_tags`
--

CREATE TABLE `region_tags` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name_ko` varchar(50) NOT NULL,
  `name_en` varchar(50) DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `restaurant_amenities`
--

CREATE TABLE `restaurant_amenities` (
  `restaurant_id` bigint NOT NULL,
  `amenity_id` int NOT NULL,
  PRIMARY KEY (`restaurant_id`,`amenity_id`),
  KEY `amenity_id` (`amenity_id`),
  CONSTRAINT `restaurant_amenities_ibfk_1` FOREIGN KEY (`restaurant_id`) REFERENCES `restaurant_info` (`destination_id`) ON DELETE CASCADE,
  CONSTRAINT `restaurant_amenities_ibfk_2` FOREIGN KEY (`amenity_id`) REFERENCES `amenities` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `restaurant_info`
--

CREATE TABLE `restaurant_info` (
  `destination_id` bigint NOT NULL,
  `main_menu` varchar(64) DEFAULT NULL,
  `price_range` varchar(32) DEFAULT NULL,
  `opening_hours` varchar(64) DEFAULT NULL,
  `break_time` varchar(32) DEFAULT NULL,
  `closed_days` varchar(32) DEFAULT NULL,
  `parking_available` tinyint(1) DEFAULT NULL,
  `pet_allowed` tinyint(1) DEFAULT NULL,
  `seat_count` int DEFAULT NULL,
  `takeout_available` tinyint(1) DEFAULT NULL,
  `delivery_available` tinyint(1) DEFAULT NULL,
  `reservation` tinyint(1) DEFAULT NULL,
  `contact_number` varchar(32) DEFAULT NULL,
  `homepage_url` varchar(255) DEFAULT NULL,
  `etc` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`destination_id`),
  CONSTRAINT `fk_restaurant_dest_id` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `restaurant_info_translations`
--

CREATE TABLE `restaurant_info_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `destination_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `main_menu` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `price_range` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `opening_hours` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `break_time` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `closed_days` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `etc` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_restaurant_info_translation` (`destination_id`,`language_code`),
  KEY `idx_restaurant_info_translation_lang` (`language_code`,`destination_id`),
  CONSTRAINT `fk_restaurant_info_translation` FOREIGN KEY (`destination_id`) REFERENCES `restaurant_info` (`destination_id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `shared_translation_cache`
--

CREATE TABLE `shared_translation_cache` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `source_hash` binary(32) NOT NULL,
  `source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `target_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `provider` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'GOOGLE',
  `translation_profile` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `detected_source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `translated_text` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `lease_token` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `lease_expires_at` datetime(6) DEFAULT NULL,
  `retry_after` datetime(6) DEFAULT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_shared_translation_exact` (`source_hash`,`source_language`,`target_language`,`provider`,`translation_profile`),
  KEY `idx_shared_translation_status_retry` (`status`,`retry_after`),
  KEY `idx_shared_translation_lease` (`status`,`lease_expires_at`),
  CONSTRAINT `chk_shared_translation_status` CHECK ((`status` in (_utf8mb4'PROCESSING',_utf8mb4'READY',_utf8mb4'FAILED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `shop_amenities`
--

CREATE TABLE `shop_amenities` (
  `shop_id` bigint NOT NULL,
  `amenity_id` int NOT NULL,
  PRIMARY KEY (`shop_id`,`amenity_id`),
  KEY `amenity_id` (`amenity_id`),
  CONSTRAINT `shop_amenities_ibfk_1` FOREIGN KEY (`shop_id`) REFERENCES `shop_info` (`destination_id`) ON DELETE CASCADE,
  CONSTRAINT `shop_amenities_ibfk_2` FOREIGN KEY (`amenity_id`) REFERENCES `amenities` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `shop_info`
--

CREATE TABLE `shop_info` (
  `destination_id` bigint NOT NULL,
  `closed_days` varchar(500) DEFAULT NULL,
  `opening_hours` varchar(1000) DEFAULT NULL,
  `main_products` varchar(255) DEFAULT NULL,
  `parking_available` tinyint(1) DEFAULT NULL,
  `contact_number` varchar(255) DEFAULT NULL,
  `homepage_url` varchar(255) DEFAULT NULL,
  `guide` text,
  PRIMARY KEY (`destination_id`),
  CONSTRAINT `fk_shop_dest_id` FOREIGN KEY (`destination_id`) REFERENCES `destinations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `shop_info_translations`
--

CREATE TABLE `shop_info_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `destination_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `closed_days` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `opening_hours` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `main_products` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `guide` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_shop_info_translation` (`destination_id`,`language_code`),
  KEY `idx_shop_info_translation_lang` (`language_code`,`destination_id`),
  CONSTRAINT `fk_shop_info_translation` FOREIGN KEY (`destination_id`) REFERENCES `shop_info` (`destination_id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `social_accounts`
--

CREATE TABLE `social_accounts` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `provider` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `provider_user_id` varchar(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `provider_email` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `provider_email_verified` tinyint(1) DEFAULT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_social_accounts_provider_user` (`provider`,`provider_user_id`),
  UNIQUE KEY `uq_social_accounts_user_provider` (`user_id`,`provider`),
  CONSTRAINT `fk_social_accounts_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_social_accounts_provider` CHECK ((`provider` in (_utf8mb4'GOOGLE',_utf8mb4'KAKAO',_utf8mb4'NAVER')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `travel_info`
--

CREATE TABLE `travel_info` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `title` varchar(255) NOT NULL,
  `content` mediumtext NOT NULL,
  `content_format` varchar(20) NOT NULL DEFAULT 'QUILL',
  `structured_content` json DEFAULT NULL,
  `scope` varchar(20) DEFAULT NULL,
  `content_type` varchar(20) NOT NULL DEFAULT 'GENERAL',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `category_id` bigint NOT NULL,
  `views` int NOT NULL DEFAULT '0',
  `is_home_featured` tinyint(1) NOT NULL DEFAULT '0',
  `home_featured_order` int NOT NULL DEFAULT '1',
  `user_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_travle_info_info_category1_idx` (`category_id`),
  KEY `fk_travle_info_users1_idx` (`user_id`),
  KEY `idx_travel_info_home_featured` (`is_home_featured`,`home_featured_order`,`id`),
  CONSTRAINT `fk_travelinfo_category` FOREIGN KEY (`category_id`) REFERENCES `info_categories` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_travelinfo_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`),
  CONSTRAINT `chk_travel_info_content_format` CHECK ((`content_format` in (_utf8mb4'QUILL',_utf8mb4'STRUCTURED'))),
  CONSTRAINT `chk_travel_info_home_featured_order` CHECK ((`home_featured_order` >= 1)),
  CONSTRAINT `chk_travel_info_is_home_featured` CHECK ((`is_home_featured` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- Table structure for table `travel_info_translations`
--

CREATE TABLE `travel_info_translations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_info_id` bigint NOT NULL,
  `language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `title` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `content` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `structured_text` json DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_info_translation` (`travel_info_id`,`language_code`),
  KEY `idx_travel_info_translation_locale` (`language_code`,`travel_info_id`),
  CONSTRAINT `fk_travel_info_translation` FOREIGN KEY (`travel_info_id`) REFERENCES `travel_info` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_chat_message_reactions`
--

CREATE TABLE `travel_plan_chat_message_reactions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `message_id` bigint NOT NULL,
  `member_id` bigint NOT NULL,
  `reaction_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_chat_message_reactions_message_member` (`message_id`,`member_id`),
  KEY `idx_travel_plan_chat_message_reactions_member` (`member_id`),
  CONSTRAINT `fk_travel_plan_chat_message_reactions_member` FOREIGN KEY (`member_id`) REFERENCES `travel_plan_members` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_travel_plan_chat_message_reactions_message` FOREIGN KEY (`message_id`) REFERENCES `travel_plan_chat_messages` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_chat_message_reactions_type` CHECK ((`reaction_type` in (_utf8mb4'LIKE',_utf8mb4'HEART',_utf8mb4'LAUGH',_utf8mb4'WOW',_utf8mb4'SAD',_utf8mb4'PARTY')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_chat_messages`
--

CREATE TABLE `travel_plan_chat_messages` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_plan_id` bigint NOT NULL,
  `sender_member_id` bigint DEFAULT NULL,
  `message_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'USER',
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `system_event_type` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `deleted_at` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_travel_plan_chat_messages_plan_id` (`travel_plan_id`,`id`),
  KEY `idx_travel_plan_chat_messages_sender` (`sender_member_id`),
  CONSTRAINT `fk_travel_plan_chat_messages_plan` FOREIGN KEY (`travel_plan_id`) REFERENCES `travel_plans` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_travel_plan_chat_messages_sender` FOREIGN KEY (`sender_member_id`) REFERENCES `travel_plan_members` (`id`) ON DELETE SET NULL,
  CONSTRAINT `chk_travel_plan_chat_messages_type` CHECK ((`message_type` in (_utf8mb4'USER',_utf8mb4'SYSTEM')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_chat_read_positions`
--

CREATE TABLE `travel_plan_chat_read_positions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_plan_id` bigint NOT NULL,
  `member_id` bigint NOT NULL,
  `last_read_message_id` bigint DEFAULT NULL,
  `last_read_at` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_chat_read_positions_plan_member` (`travel_plan_id`,`member_id`),
  KEY `idx_travel_plan_chat_read_positions_member` (`member_id`),
  KEY `idx_travel_plan_chat_read_positions_last_message` (`last_read_message_id`),
  CONSTRAINT `fk_travel_plan_chat_read_positions_last_message` FOREIGN KEY (`last_read_message_id`) REFERENCES `travel_plan_chat_messages` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_travel_plan_chat_read_positions_member` FOREIGN KEY (`member_id`) REFERENCES `travel_plan_members` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_travel_plan_chat_read_positions_plan` FOREIGN KEY (`travel_plan_id`) REFERENCES `travel_plans` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_days`
--

CREATE TABLE `travel_plan_days` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_plan_id` bigint NOT NULL,
  `day_number` int NOT NULL,
  `plan_date` date NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_days_plan_day_number` (`travel_plan_id`,`day_number`),
  UNIQUE KEY `uk_travel_plan_days_plan_date` (`travel_plan_id`,`plan_date`),
  CONSTRAINT `fk_travel_plan_days_plan` FOREIGN KEY (`travel_plan_id`) REFERENCES `travel_plans` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_days_day_number` CHECK ((`day_number` >= 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_final_days`
--

CREATE TABLE `travel_plan_final_days` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `snapshot_id` bigint NOT NULL,
  `day_number` int NOT NULL,
  `plan_date` date NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_final_days_snapshot_day_number` (`snapshot_id`,`day_number`),
  UNIQUE KEY `uk_travel_plan_final_days_snapshot_date` (`snapshot_id`,`plan_date`),
  CONSTRAINT `fk_travel_plan_final_days_snapshot` FOREIGN KEY (`snapshot_id`) REFERENCES `travel_plan_final_snapshots` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_final_days_day_number` CHECK ((`day_number` >= 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_final_item_alternatives`
--

CREATE TABLE `travel_plan_final_item_alternatives` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `final_item_id` bigint NOT NULL,
  `alternative_order` int NOT NULL,
  `condition_label` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `tag` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_final_item_alternatives_item_order` (`final_item_id`,`alternative_order`),
  CONSTRAINT `fk_travel_plan_final_item_alternatives_item` FOREIGN KEY (`final_item_id`) REFERENCES `travel_plan_final_items` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_final_item_alternatives_order` CHECK ((`alternative_order` in (1,2)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_final_items`
--

CREATE TABLE `travel_plan_final_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `final_day_id` bigint NOT NULL,
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `tag` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `display_order` int NOT NULL DEFAULT '1',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_travel_plan_final_items_day_order` (`final_day_id`,`display_order`,`id`),
  CONSTRAINT `fk_travel_plan_final_items_day` FOREIGN KEY (`final_day_id`) REFERENCES `travel_plan_final_days` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_final_items_display_order` CHECK ((`display_order` >= 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_final_members`
--

CREATE TABLE `travel_plan_final_members` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `snapshot_id` bigint NOT NULL,
  `user_id` bigint DEFAULT NULL,
  `display_name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `role` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `hidden_at` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_final_members_snapshot_display_name` (`snapshot_id`,`display_name`),
  UNIQUE KEY `uk_travel_plan_final_members_snapshot_user` (`snapshot_id`,`user_id`),
  KEY `idx_travel_plan_final_members_user_visible` (`user_id`,`hidden_at`,`snapshot_id`),
  CONSTRAINT `fk_travel_plan_final_members_snapshot` FOREIGN KEY (`snapshot_id`) REFERENCES `travel_plan_final_snapshots` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_travel_plan_final_members_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_final_snapshots`
--

CREATE TABLE `travel_plan_final_snapshots` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_plan_id` bigint NOT NULL,
  `title` varchar(150) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `start_date` date NOT NULL,
  `end_date` date NOT NULL,
  `representative_image_url` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `finalized_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_final_snapshots_plan` (`travel_plan_id`),
  KEY `idx_travel_plan_final_snapshots_finalized` (`finalized_at`,`id`),
  CONSTRAINT `fk_travel_plan_final_snapshots_plan` FOREIGN KEY (`travel_plan_id`) REFERENCES `travel_plans` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_final_snapshots_date_range` CHECK ((`end_date` >= `start_date`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_invitations`
--

CREATE TABLE `travel_plan_invitations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_plan_id` bigint NOT NULL,
  `created_by_user_id` bigint NOT NULL,
  `token_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `token_encrypted` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'AES-256/GCM(raw token). IV+ciphertext+tag 를 Base64url 로 저장, 평문 미보관. ACTIVE 링크 재표시 전용이며 REPLACED/DISABLED 시 NULL',
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE',
  `invalidated_at` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_invitations_token_hash` (`token_hash`),
  KEY `idx_travel_plan_invitations_plan_status` (`travel_plan_id`,`status`,`created_at`),
  KEY `idx_travel_plan_invitations_created_by` (`created_by_user_id`),
  CONSTRAINT `fk_travel_plan_invitations_created_by` FOREIGN KEY (`created_by_user_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_travel_plan_invitations_plan` FOREIGN KEY (`travel_plan_id`) REFERENCES `travel_plans` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_item_alternatives`
--

CREATE TABLE `travel_plan_item_alternatives` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_plan_item_id` bigint NOT NULL,
  `alternative_order` int NOT NULL,
  `condition_label` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `tag` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_by_member_id` bigint DEFAULT NULL,
  `version` int NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_item_alternatives_item_order` (`travel_plan_item_id`,`alternative_order`),
  KEY `idx_travel_plan_item_alternatives_created_by_member` (`created_by_member_id`),
  CONSTRAINT `fk_travel_plan_item_alternatives_created_by_member` FOREIGN KEY (`created_by_member_id`) REFERENCES `travel_plan_members` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_travel_plan_item_alternatives_item` FOREIGN KEY (`travel_plan_item_id`) REFERENCES `travel_plan_items` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_item_alternatives_order` CHECK ((`alternative_order` in (1,2))),
  CONSTRAINT `chk_travel_plan_item_alternatives_version` CHECK ((`version` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_items`
--

CREATE TABLE `travel_plan_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_plan_day_id` bigint NOT NULL,
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `tag` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `display_order` int NOT NULL DEFAULT '1',
  `created_by_member_id` bigint DEFAULT NULL,
  `version` int NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_travel_plan_items_day_order` (`travel_plan_day_id`,`display_order`,`id`),
  KEY `idx_travel_plan_items_created_by_member` (`created_by_member_id`),
  CONSTRAINT `fk_travel_plan_items_created_by_member` FOREIGN KEY (`created_by_member_id`) REFERENCES `travel_plan_members` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_travel_plan_items_day` FOREIGN KEY (`travel_plan_day_id`) REFERENCES `travel_plan_days` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_items_display_order` CHECK ((`display_order` >= 1)),
  CONSTRAINT `chk_travel_plan_items_version` CHECK ((`version` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_member_settings`
--

CREATE TABLE `travel_plan_member_settings` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `member_id` bigint NOT NULL,
  `chat_sound_enabled` tinyint NOT NULL DEFAULT '0',
  `browser_notification_enabled` tinyint NOT NULL DEFAULT '0',
  `message_preview_enabled` tinyint NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_member_settings_member` (`member_id`),
  CONSTRAINT `fk_travel_plan_member_settings_member` FOREIGN KEY (`member_id`) REFERENCES `travel_plan_members` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_member_settings_browser_notification` CHECK ((`browser_notification_enabled` in (0,1))),
  CONSTRAINT `chk_travel_plan_member_settings_chat_sound` CHECK ((`chat_sound_enabled` in (0,1))),
  CONSTRAINT `chk_travel_plan_member_settings_message_preview` CHECK ((`message_preview_enabled` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_members`
--

CREATE TABLE `travel_plan_members` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_plan_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `display_name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `role` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'MEMBER',
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE',
  `rejoin_allowed` tinyint(1) NOT NULL DEFAULT '1',
  `joined_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `left_at` timestamp NULL DEFAULT NULL,
  `removed_at` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_members_plan_user` (`travel_plan_id`,`user_id`),
  UNIQUE KEY `uk_travel_plan_members_plan_display_name` (`travel_plan_id`,`display_name`),
  KEY `idx_travel_plan_members_user_status` (`user_id`,`status`,`travel_plan_id`),
  KEY `idx_travel_plan_members_plan_role_status` (`travel_plan_id`,`role`,`status`),
  CONSTRAINT `fk_travel_plan_members_plan` FOREIGN KEY (`travel_plan_id`) REFERENCES `travel_plans` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_travel_plan_members_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_poll_options`
--

CREATE TABLE `travel_plan_poll_options` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `poll_id` bigint NOT NULL,
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `display_order` int NOT NULL DEFAULT '1',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_travel_plan_poll_options_poll_order` (`poll_id`,`display_order`,`id`),
  CONSTRAINT `fk_travel_plan_poll_options_poll` FOREIGN KEY (`poll_id`) REFERENCES `travel_plan_polls` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_travel_plan_poll_options_display_order` CHECK ((`display_order` >= 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_poll_vote_selections`
--

CREATE TABLE `travel_plan_poll_vote_selections` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `vote_id` bigint NOT NULL,
  `option_id` bigint NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_poll_vote_selections_vote_option` (`vote_id`,`option_id`),
  KEY `idx_travel_plan_poll_vote_selections_option` (`option_id`),
  CONSTRAINT `fk_travel_plan_poll_vote_selections_option` FOREIGN KEY (`option_id`) REFERENCES `travel_plan_poll_options` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_travel_plan_poll_vote_selections_vote` FOREIGN KEY (`vote_id`) REFERENCES `travel_plan_poll_votes` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_poll_votes`
--

CREATE TABLE `travel_plan_poll_votes` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `poll_id` bigint NOT NULL,
  `member_id` bigint DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_travel_plan_poll_votes_poll_member` (`poll_id`,`member_id`),
  KEY `idx_travel_plan_poll_votes_member` (`member_id`),
  CONSTRAINT `fk_travel_plan_poll_votes_member` FOREIGN KEY (`member_id`) REFERENCES `travel_plan_members` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_travel_plan_poll_votes_poll` FOREIGN KEY (`poll_id`) REFERENCES `travel_plan_polls` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plan_polls`
--

CREATE TABLE `travel_plan_polls` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `travel_plan_id` bigint NOT NULL,
  `created_by_member_id` bigint DEFAULT NULL,
  `title` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `selection_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `result_visibility` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `close_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `deadline_at` timestamp NULL DEFAULT NULL,
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'OPEN',
  `close_reason` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `closed_at` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_travel_plan_polls_plan_status_created` (`travel_plan_id`,`status`,`created_at`),
  KEY `idx_travel_plan_polls_plan_closed` (`travel_plan_id`,`status`,`closed_at`),
  KEY `idx_travel_plan_polls_created_by_member` (`created_by_member_id`),
  KEY `idx_travel_plan_polls_deadline` (`status`,`close_type`,`deadline_at`),
  CONSTRAINT `fk_travel_plan_polls_created_by_member` FOREIGN KEY (`created_by_member_id`) REFERENCES `travel_plan_members` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_travel_plan_polls_plan` FOREIGN KEY (`travel_plan_id`) REFERENCES `travel_plans` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `travel_plans`
--

CREATE TABLE `travel_plans` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_by_user_id` bigint NOT NULL,
  `title` varchar(150) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `start_date` date NOT NULL,
  `end_date` date NOT NULL,
  `representative_image_url` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE',
  `last_activity_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `finalized_at` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_travel_plans_created_by_user_id` (`created_by_user_id`),
  KEY `idx_travel_plans_status_activity` (`status`,`last_activity_at`,`id`),
  CONSTRAINT `fk_travel_plans_created_by_user` FOREIGN KEY (`created_by_user_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `chk_travel_plans_date_range` CHECK ((`end_date` >= `start_date`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `user_account_actions`
--

CREATE TABLE `user_account_actions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL COMMENT '조치 대상 회원',
  `action_type` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'FORCED_WITHDRAWAL',
  `sanction_id` bigint DEFAULT NULL COMMENT '이어진 제재가 있으면 연결(없으면 NULL)',
  `reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '조치 사유',
  `admin_note` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci COMMENT '내부 메모(비공개)',
  `created_by` bigint NOT NULL COMMENT '조치 관리자',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user_account_actions_user_created` (`user_id`,`created_at`,`id`),
  KEY `idx_user_account_actions_type_created` (`action_type`,`created_at`,`id`),
  KEY `idx_user_account_actions_admin_created` (`created_by`,`created_at`),
  KEY `idx_user_account_actions_sanction` (`sanction_id`),
  CONSTRAINT `fk_user_account_actions_admin` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_user_account_actions_sanction` FOREIGN KEY (`sanction_id`) REFERENCES `user_sanctions` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_user_account_actions_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `user_appeals`
--

CREATE TABLE `user_appeals` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `sanction_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT(이메일 인증 대기) | PENDING | APPROVED | REJECTED',
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci COMMENT '제출 시 채워짐',
  `token_hash` char(64) CHARACTER SET ascii COLLATE ascii_general_ci DEFAULT NULL,
  `token_exp` datetime DEFAULT NULL,
  `requested_at` datetime DEFAULT NULL COMMENT '인증메일 발송 시각(쿨다운)',
  `verified_at` datetime DEFAULT NULL,
  `submitted_at` datetime DEFAULT NULL,
  `admin_id` bigint DEFAULT NULL,
  `admin_reply` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '승인/기각 사유',
  `handled_at` datetime DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `pending_sanction_id` bigint GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'PENDING') then `sanction_id` end)) VIRTUAL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_user_appeals_token` (`token_hash`),
  UNIQUE KEY `uq_user_appeals_pending` (`pending_sanction_id`),
  KEY `idx_user_appeals_status_created` (`status`,`created_at`,`id`),
  KEY `idx_user_appeals_sanction` (`sanction_id`),
  KEY `idx_user_appeals_user_created` (`user_id`,`created_at`),
  KEY `fk_user_appeals_admin` (`admin_id`),
  CONSTRAINT `fk_user_appeals_admin` FOREIGN KEY (`admin_id`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_user_appeals_sanction` FOREIGN KEY (`sanction_id`) REFERENCES `user_sanctions` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_user_appeals_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `user_policy_consents`
--

CREATE TABLE `user_policy_consents` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `policy_version_id` bigint NOT NULL,
  `agreed` tinyint(1) NOT NULL,
  `locale` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `consent_source` varchar(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `idx_user_policy_consent_user` (`user_id`,`policy_version_id`,`created_at`),
  KEY `idx_user_policy_consent_version` (`policy_version_id`,`created_at`),
  CONSTRAINT `fk_user_policy_consent_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_user_policy_consent_version` FOREIGN KEY (`policy_version_id`) REFERENCES `policy_versions` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `chk_user_policy_consent_locale` CHECK ((`locale` in (_utf8mb4'ko',_utf8mb4'en',_utf8mb4'ja',_utf8mb4'zh-CN',_utf8mb4'zh-TW'))),
  CONSTRAINT `chk_user_policy_consent_source` CHECK ((`consent_source` in (_utf8mb4'SIGNUP',_utf8mb4'SOCIAL_SIGNUP',_utf8mb4'MYPAGE',_utf8mb4'RECONSENT')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `user_posts`
--

CREATE TABLE `user_posts` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `title` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `title_source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'und',
  `content` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
  `content_source_language` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'und',
  `post_type` varchar(20) CHARACTER SET utf8mb3 NOT NULL,
  `views` int NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted_at` timestamp NULL DEFAULT NULL,
  `deleted` tinyint DEFAULT '0',
  `user_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_user_post_users1_idx` (`user_id`),
  CONSTRAINT `fk_userposts_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

--
-- Table structure for table `user_sanctions`
--

CREATE TABLE `user_sanctions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'TEMPORARY | PERMANENT',
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE | EXPIRED | LIFTED',
  `reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '회원 안내용 사유',
  `admin_note` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci COMMENT '내부 메모(비공개)',
  `previous_status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '제재 직전 users.status (해제 시 복원)',
  `starts_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `expires_at` datetime DEFAULT NULL COMMENT 'TEMPORARY만 값 존재, PERMANENT는 NULL',
  `released_at` datetime DEFAULT NULL,
  `released_by` bigint DEFAULT NULL,
  `released_via` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'ADMIN | APPEAL | SYSTEM',
  `release_reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `created_by` bigint NOT NULL COMMENT '조치 관리자',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `active_user_id` bigint GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'ACTIVE') then `user_id` end)) VIRTUAL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_user_sanctions_active` (`active_user_id`),
  KEY `idx_user_sanctions_user_created` (`user_id`,`created_at`,`id`),
  KEY `idx_user_sanctions_expiry` (`status`,`expires_at`),
  KEY `idx_user_sanctions_status_created` (`status`,`created_at`,`id`),
  KEY `fk_user_sanctions_admin` (`created_by`),
  KEY `fk_user_sanctions_release` (`released_by`),
  CONSTRAINT `fk_user_sanctions_admin` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_user_sanctions_release` FOREIGN KEY (`released_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_user_sanctions_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

--
-- Table structure for table `users`
--

CREATE TABLE `users` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `full_name` varchar(50) DEFAULT NULL,
  `user_phone` varchar(20) DEFAULT NULL,
  `user_birth` date DEFAULT NULL,
  `user_email` varchar(100) DEFAULT NULL,
  `user_password` varchar(255) DEFAULT NULL,
  `nickname` varchar(50) NOT NULL,
  `user_role` varchar(50) NOT NULL,
  `verification_token` varchar(255) DEFAULT NULL,
  `verification_token_exp` datetime DEFAULT NULL,
  `verification_requested_at` datetime DEFAULT NULL,
  `email_verification_purpose` varchar(30) DEFAULT NULL COMMENT '이메일 인증 진행 사유. LEGACY_SOCIAL_EMAIL = 예전 Kakao/Naver 회원 이메일 보완. 그 외 인증은 NULL',
  `profile_image` varchar(255) DEFAULT NULL,
  `status` enum('INACTIVE','ACTIVE','SUSPENDED','DEACTIVATED','RESTRICTED','WITHDRAWAL_PENDING') NOT NULL DEFAULT 'INACTIVE',
  `last_login` timestamp NULL DEFAULT NULL,
  `deleted_at` timestamp NULL DEFAULT NULL,
  `withdrawal_requested_at` datetime(6) DEFAULT NULL,
  `purge_scheduled_at` datetime(6) DEFAULT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `reset_token` varchar(255) DEFAULT NULL,
  `reset_token_exp` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `nickname_UNIQUE` (`nickname`),
  UNIQUE KEY `user_email_UNIQUE` (`user_email`),
  UNIQUE KEY `verification_token_UNIQUE` (`verification_token`),
  KEY `idx_users_withdrawal_purge` (`status`,`purge_scheduled_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

--
-- 부록: 개발 DB 수동 백업 테이블 (정식 스키마 아님)
-- 비고: 개발 DB에만 있는 수동 백업 테이블. PK·인덱스·FK가 없고 현재 코드 사용처 확인되지 않음.
--       이름으로 보아 diary_elements 좌표 마이그레이션(A5) 전 백업으로 보이며, 운영 DB 존재 여부는 이 덤프로 알 수 없다.
--

CREATE TABLE `diary_elements_backup_before_a5` (
  `id` bigint NOT NULL DEFAULT '0',
  `page_id` bigint NOT NULL,
  `element_type` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `text_content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `image_url` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `style_type` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `color_type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `photo_style` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_font` varchar(30) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `text_color` varchar(7) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `position_x` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `position_y` decimal(6,5) NOT NULL DEFAULT '0.00000',
  `width` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `height` decimal(6,5) NOT NULL DEFAULT '0.30000',
  `rotation` decimal(6,2) NOT NULL DEFAULT '0.00',
  `z_index` int NOT NULL DEFAULT '0',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;
