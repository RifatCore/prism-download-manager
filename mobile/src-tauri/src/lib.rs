//! Prism for Android: a small shell over the desktop app's download engine.

use prism_core::events::CoreEvent;
use prism_core::huggingface::{self, Link};
use prism_core::manager::{Core, CoreOptions, NewItem, StartMode, VideoDecision};
use prism_core::model::Progress;
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};
use tauri::{Manager, State};

/// For the foreground service, which asks from outside Tauri.
static CORE: OnceLock<Core> = OnceLock::new();
/// Latest live progress (speed, ETA) per item.
static LIVE: Mutex<Option<HashMap<String, Progress>>> = Mutex::new(None);

const DOWNLOAD_DIR: &str = "/storage/emulated/0/Download/Prism";

#[tauri::command]
fn list(core: State<Core>) -> serde_json::Value {
    let mut items = core.bootstrap().items;
    items.retain(|i| !i.trashed);
    items.reverse();
    let mut out = serde_json::json!(items);
    let live = LIVE.lock().unwrap();
    for item in out.as_array_mut().into_iter().flatten() {
        let Some(p) = live
            .as_ref()
            .and_then(|m| m.get(item["id"].as_str().unwrap_or_default()))
        else {
            continue;
        };
        // Every running state: the reason for a slow connect or a retry is in `detail`.
        if ["queued", "connecting", "downloading", "retrying", "processing"]
            .contains(&item["status"].as_str().unwrap_or_default())
        {
            item["status"] = serde_json::json!(p.status);
            item["downloaded"] = p.downloaded.into();
            item["size"] = serde_json::json!(p.size);
            item["speed"] = p.speed.into();
            item["eta"] = serde_json::json!(p.eta_secs);
            item["liveConnections"] = p.connections.into();
            item["detail"] = serde_json::json!(p.detail);
            item["fraction"] = serde_json::json!(p.fraction);
        }
    }
    out
}

#[tauri::command]
async fn probe_video(core: State<'_, Core>, url: String) -> Result<serde_json::Value, String> {
    core.probe_video_for_window(url.trim())
        .await
        .map_err(|e| format!("{e:#}"))
}

#[tauri::command]
async fn confirm_video(core: State<'_, Core>, decision: VideoDecision) -> Result<(), String> {
    core.confirm_video(decision)
        .map(|_| ())
        .map_err(|e| format!("{e:#}"))
}

#[tauri::command]
fn add(core: State<Core>, url: String) -> Result<(), String> {
    let url = url.trim().to_string();
    if !["http://", "https://", "ftp://", "ftps://"].iter().any(|p| url.starts_with(p)) {
        return Err("Enter an http(s) or ftp link".into());
    }
    // A Hugging Face "/blob/" link is a web page: download the file behind it instead.
    let url = match huggingface::parse(&url, huggingface::DEFAULT_ENDPOINT) {
        Some(Link::FilePage(file)) => file,
        Some(Link::Repo(_)) => {
            return Err("This page has many files. Open one file and paste its link.".into());
        }
        None => url,
    };
    let item = NewItem { url, ..Default::default() };
    core.add_items(vec![item], StartMode::Now)
        .map(|_| ())
        .map_err(|e| format!("{e:#}"))
}

/// Connections per file, used by the engine for downloads added from now on.
#[tauri::command]
fn set_connections(core: State<Core>, count: u8) -> Result<(), String> {
    core.update_settings(&serde_json::json!({
        "downloads": { "defaultConnections": count.clamp(1, 32) }
    }))
    .map(|_| ())
    .map_err(|e| format!("{e:#}"))
}

/// Per-connection ranges and speeds plus the total speed history of one download.
#[tauri::command]
fn details(core: State<Core>, id: String) -> serde_json::Value {
    serde_json::json!(core.item_details(&id))
}

#[tauri::command]
fn start(core: State<Core>, id: String) {
    core.start_items(&[id]);
}

#[tauri::command]
fn pause(core: State<Core>, id: String) {
    core.pause_items(&[id]);
}

/// Removes the entry from the list; the downloaded file stays.
#[tauri::command]
async fn remove(core: State<'_, Core>, id: String) -> Result<(), String> {
    core.delete_items(&[id], false, true)
        .await
        .map_err(|e| format!("{e:#}"))
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .setup(|app| {
            let data_dir = app.path().app_data_dir()?;
            let core = tauri::async_runtime::block_on(Core::start(CoreOptions {
                data_dir,
                ipc: false,
                clipboard: false,
            }))
            .map_err(|e| format!("Prism failed to start: {e:#}"))?;
            let mut settings = serde_json::json!({
                "downloads": { "defaultDir": DOWNLOAD_DIR }
            });
            // Set up by MainActivity: links to the bundled yt-dlp and ffmpeg.
            if let Ok(bin) = std::env::var("PRISM_BIN") {
                settings["video"] = serde_json::json!({
                    "ytdlpPath": format!("{bin}/yt-dlp"),
                    "ffmpegPath": format!("{bin}/ffmpeg"),
                    "autoUpdate": false,
                });
            }
            core.update_settings(&settings)
                .map_err(|e| format!("{e:#}"))?;
            let mut events = core.subscribe();
            tauri::async_runtime::spawn(async move {
                loop {
                    match events.recv().await {
                        Ok(CoreEvent::Progress(batch)) => {
                            let mut live = LIVE.lock().unwrap();
                            let map = live.get_or_insert_default();
                            map.extend(batch.into_iter().map(|p| (p.id.clone(), p)));
                        }
                        Ok(_) => {}
                        // Lagging only drops old progress.
                        Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => {}
                        Err(_) => break,
                    }
                }
            });
            let _ = CORE.set(core.clone());
            app.manage(core);
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            list,
            add,
            start,
            pause,
            remove,
            probe_video,
            confirm_video,
            set_connections,
            details
        ])
        .run(tauri::generate_context!())
        .expect("error while running Prism");
}

/// HTTPS certificate checks go through Android's verifier, which needs the app context.
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_prism_manager_MainActivity_initTls<'l>(
    mut env: jni::EnvUnowned<'l>,
    _activity: jni::objects::JObject<'l>,
    context: jni::objects::JObject<'l>,
) {
    env.with_env(|env| rustls_platform_verifier::android::init_with_env(env, context))
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>();
}

/// Notification text for the foreground service; empty when nothing is running.
fn running() -> String {
    let Some(core) = CORE.get() else {
        return String::new();
    };
    let ids: Vec<String> = core
        .bootstrap()
        .items
        .iter()
        .filter(|i| !i.trashed)
        .filter(|i| {
            let status = serde_json::json!(i.status);
            ["queued", "connecting", "downloading", "retrying", "processing"]
                .contains(&status.as_str().unwrap_or_default())
        })
        .map(|i| i.id.clone())
        .collect();
    if ids.is_empty() {
        return String::new();
    }
    let live = LIVE.lock().unwrap();
    let speed: u64 = ids
        .iter()
        .filter_map(|id| live.as_ref()?.get(id))
        .map(|p| p.speed)
        .sum();
    format!("{} active · {:.1} MB/s", ids.len(), speed as f64 / 1_048_576.0)
}

#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_prism_manager_DownloadService_status<'l>(
    mut env: jni::EnvUnowned<'l>,
    _service: jni::objects::JObject<'l>,
) -> jni::objects::JString<'l> {
    env.with_env(|env| env.new_string(running()))
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}
