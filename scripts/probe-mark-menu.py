#!/usr/bin/env python3
"""Verify layout and focus with anonymous local states in an emulator."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import threading

parser = argparse.ArgumentParser()
parser.add_argument("--device", required=True)
parser.add_argument("--runner", required=True)
parser.add_argument("--output", required=True, type=Path)
parser.add_argument("--mode", choices=("selected-panel", "shared-sources", "list-refresh", "card-marks", "poster-backdrop", "reviews-layout", "pac-cancellation", "pac-live", "pac-engine", "connection-checks", "proxy-settings", "catalog-layout", "mobile-marks", "mark-menu-layout", "details-progress-layout", "history-clear-layout", "ui-screens-layout", "ui-dialogs-layout", "series-list-engine", "shared-card-cache", "cache-memory"), default="mark-menu-layout")
parser.add_argument("--theme", default="plain")
args = parser.parse_args()
if not args.device.startswith("emulator-"):
    parser.error("This probe runs only on an emulator")
args.output.mkdir(parents=True, exist_ok=True)
adb = ["adb", "-s", args.device]
process = subprocess.Popen(adb + ["shell", "am", "instrument", "-w", "-r", "-e", "mode", args.mode, "-e", "theme", args.theme, args.runner],
                           stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
long_probes = ("shared-card-cache", "cache-memory", "ui-screens-layout", "ui-dialogs-layout")
# The full TV walkthrough includes search, comments, settings, and every dialog.
timeout = 600 if args.mode == "ui-screens-layout" else 300 if args.mode in long_probes else 180
watchdog = threading.Timer(timeout, process.kill)
watchdog.daemon = True
watchdog.start()
fields = {}
allowed = {"selected_panel", "native_size_preserved", "poster_centered", "menu_navigation", "resume_shared", "continue_shared", "independent_resume_requests", "shared_resume_requests", "independent_entry_objects", "shared_entry_objects", "independent_resume_ready_us", "shared_resume_ready_us", "independent_continue_builds", "shared_continue_builds", "independent_season_reads", "shared_season_reads", "heap_before_kib", "heap_after_kib", "snapshot_rows", "failure_detail", "list_visibility", "background_refresh_preserved", "single_refresh", "network_prepared_first", "visited_lists", "refresh_dispatches", "mark_reactive", "unrelated_card_unchanged", "post_without_readback", "root_compositions", "theme_parameters_cached", "text_focus_dependencies", "fallback_background", "theme_contract", "list_background_tracks_selection", "background_under_menu", "backdrop_cache_bytes", "reader_scroll", "webview_policy_enforced", "main_thread_cancellation", "pac_compact_row", "pac_same_layout", "pac_unlimited", "failure_transport_detail", "https_status", "preferred_connected", "failure_transport", "live_https_proxy", "parallel_evaluators_serialized", "normal_video", "first_route_type", "original_pac_prepared", "live_site", "live_posters", "live_video", "live_github", "failure_site", "failure_posters", "failure_video", "pac_modes", "pac_countdown", "parser_process_released", "main_pss_before_kib", "main_pss_after_kib", "dns_and_all_domains", "invalid_pac_rejected", "timeout_releases_parser", "four_modes_preserve_manual_parameters", "live_available", "live_blocked", "live_recovered", "proxy_saved", "proxy_cancelled", "proxy_fail_closed", "session_readable", "memory_measured", "read_only", "native_total_kib", "native_common_kib", "native_private_kib", "poster_kib", "poster_limit_kib", "poster_keys", "live_card_records", "native_shared", "private_cleared", "memory_bounded", "cache_records", "cache_heap_growth_kib", "descriptions_prefetched", "append_bounded", "window_bounded", "prefetch_toggle", "geometry_stable", "refresh_focus_preserved", "save_focus_preserved", "blocked_actions", "fixture_only",
           "grid_return", "startup_selection", "account_recovery", "focus_preserved", "progress_visible", "text_centered", "screens_verified", "dialogs_verified",
           "mark_removal_focus", "series_cache_refresh_verified", "session_recovery_verified",
           "sort_reset", "filter_reset", "defaults_reset", "refresh_failure_preserved",
           "solid_series_placeholder", "delayed_poster_without_icon", "system_icon_preserved", "menu_backdrop_context",
           "script_success", "failure_type", "failure_phase", "failure_line", "failure_geometry", "failure_focus", "failure_counts", "artifacts"}
for line in process.stdout:
    if line.startswith("INSTRUMENTATION_STATUS: phase="):
        phase = line.strip().split("=", 1)[1]
        if re.fullmatch(r"[a-z_]+", phase):
            print("phase=" + phase, flush=True)
    if line.startswith("INSTRUMENTATION_RESULT: "):
        key, separator, value = line.strip().removeprefix("INSTRUMENTATION_RESULT: ").partition("=")
        if separator and key in allowed and re.fullmatch(r"[A-Za-z0-9_./:-]+", value):
            fields[key] = value == "true" if value in ("true", "false") else value
code = process.wait(timeout=10)
watchdog.cancel()
remote = fields.pop("artifacts", None)
artifact_dir = "selected-panel-probe" if args.mode == "selected-panel" else "shared-sources-probe" if args.mode == "shared-sources" else "list-refresh-probe" if args.mode == "list-refresh" else "card-marks-probe" if args.mode == "card-marks" else "poster-backdrop-probe" if args.mode == "poster-backdrop" else "reviews-probe" if args.mode == "reviews-layout" else "pac-probe" if args.mode == "pac-engine" else "connection-checks-probe" if args.mode == "connection-checks" else "proxy-settings-probe" if args.mode == "proxy-settings" else "catalog-layout-probe" if args.mode == "catalog-layout" else "cache-memory-probe" if args.mode == "cache-memory" else "shared-card-cache-probe" if args.mode == "shared-card-cache" else "series-list-probe" if args.mode == "series-list-engine" else "ui-screens-probe" if args.mode in ("ui-screens-layout", "ui-dialogs-layout", "mobile-marks") else "details-progress-probe" if args.mode == "details-progress-layout" else "history-clear-probe" if args.mode == "history-clear-layout" else "mark-menu-probe"
if isinstance(remote, str) and re.fullmatch(r"/storage/emulated/0/Android/data/ru\.seasonvar\.tv/files/" + artifact_dir + r"/run-[0-9]+", remote):
    copied = subprocess.run(adb + ["pull", remote + "/.", str(args.output)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    fields["artifacts_copied"] = copied.returncode == 0
(args.output / "result.json").write_text(json.dumps(fields, indent=2))
print(json.dumps(fields, sort_keys=True))
checks = ("geometry_stable", "refresh_focus_preserved", "save_focus_preserved", "blocked_actions", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "mark-menu-layout":
    checks += ("series_cache_refresh_verified", "background_refresh_preserved")
if args.mode == "selected-panel":
    checks = ("selected_panel", "native_size_preserved", "poster_centered", "geometry_stable", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "shared-sources":
    checks = ("resume_shared", "continue_shared", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "list-refresh":
    checks = ("grid_return", "menu_navigation", "startup_selection", "account_recovery", "list_visibility", "background_refresh_preserved", "single_refresh", "network_prepared_first", "geometry_stable", "focus_preserved", "mark_removal_focus", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "card-marks":
    checks = ("mark_reactive", "unrelated_card_unchanged", "post_without_readback", "geometry_stable", "focus_preserved", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "poster-backdrop":
    checks = ("theme_parameters_cached", "text_focus_dependencies", "theme_contract", "list_background_tracks_selection", "fallback_background", "prefetch_toggle", "background_under_menu", "geometry_stable", "focus_preserved", "memory_bounded", "fixture_only", "script_success", "artifacts_copied")
    checks += ("solid_series_placeholder", "delayed_poster_without_icon", "system_icon_preserved", "menu_backdrop_context")
if args.mode == "reviews-layout":
    checks = ("geometry_stable", "focus_preserved", "reader_scroll", "append_bounded", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "pac-cancellation":
    checks = ("main_thread_cancellation", "fixture_only", "script_success")
if args.mode == "pac-live":
    checks = ("live_https_proxy", "original_pac_prepared", "live_site", "live_posters", "normal_video", "live_github", "read_only", "script_success")
if args.mode == "pac-engine":
    checks = ("webview_policy_enforced", "parallel_evaluators_serialized", "parser_process_released", "dns_and_all_domains", "invalid_pac_rejected", "timeout_releases_parser", "four_modes_preserve_manual_parameters", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "connection-checks":
    checks = ("geometry_stable", "refresh_focus_preserved", "live_available", "live_blocked", "live_recovered", "script_success", "artifacts_copied")
if args.mode == "proxy-settings":
    checks = ("pac_compact_row", "pac_same_layout", "pac_unlimited", "pac_modes", "pac_countdown", "proxy_saved", "proxy_cancelled", "proxy_fail_closed", "session_readable", "text_centered", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "details-progress-layout":
    checks = ("geometry_stable", "focus_preserved", "progress_visible", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "history-clear-layout":
    checks = ("geometry_stable", "text_centered", "focus_preserved", "blocked_actions", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "ui-screens-layout":
    checks = ("screens_verified", "dialogs_verified", "text_centered", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "mobile-marks":
    checks = ("dialogs_verified", "series_cache_refresh_verified", "session_recovery_verified", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "ui-dialogs-layout":
    checks = ("dialogs_verified", "text_centered", "fixture_only", "script_success", "artifacts_copied")
if args.mode in ("series-list-engine", "shared-card-cache"):
    checks = ("descriptions_prefetched", "append_bounded", "window_bounded", "prefetch_toggle", "geometry_stable", "focus_preserved", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "shared-card-cache":
    checks += ("native_shared", "private_cleared", "memory_bounded")
if args.mode == "catalog-layout":
    checks = ("sort_reset", "filter_reset", "defaults_reset", "refresh_failure_preserved",
              "window_bounded", "focus_preserved", "geometry_stable", "text_centered", "fixture_only", "script_success", "artifacts_copied")
if args.mode == "cache-memory":
    checks = ("memory_measured", "read_only", "script_success", "artifacts_copied")
if code or any(fields.get(key) is not True for key in checks):
    raise SystemExit(1)
