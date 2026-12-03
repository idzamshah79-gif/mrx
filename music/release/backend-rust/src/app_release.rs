use crate::config::{sanitize_official_release_url, AppConfig, OFFICIAL_RELEASES_PAGE};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppReleaseInfo {
    pub package_id: String,
    pub latest_version_name: String,
    pub latest_version_code: i32,
    pub min_supported_version_code: i32,
    pub release_notes: String,
    pub apk_download_url: String,
    pub apk_file_size: i64,
    pub apk_sha256: String,
    pub release_channel: String,
    pub required_update: bool,
    pub releases_url: String,
}

impl AppReleaseInfo {
    pub fn from_config(cfg: &AppConfig) -> Self {
        Self {
            package_id: cfg.app_package_id.clone(),
            latest_version_name: cfg.app_version_name.clone(),
            latest_version_code: cfg.app_version_code,
            min_supported_version_code: cfg.app_min_version_code,
            release_notes: cfg.app_release_notes.clone(),
            apk_download_url: sanitize_official_release_url(&cfg.app_apk_url),
            apk_file_size: cfg.app_apk_size,
            apk_sha256: cfg.app_apk_sha256.clone(),
            release_channel: cfg.app_channel.clone(),
            required_update: cfg.app_required,
            releases_url: OFFICIAL_RELEASES_PAGE.to_string(),
        }
    }
}
