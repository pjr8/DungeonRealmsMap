#!/usr/bin/env bash
set -euo pipefail

tool_dir=$(cd -- "$(dirname -- "$0")" && pwd)
project_dir=$(cd -- "$tool_dir/../.." && pwd)
if [[ $# -lt 1 || $# -gt 3 ]]; then
    echo "Usage: bash tools/client-smoke/run.sh <mod.jar> [report-directory] [baseline]" >&2
    exit 2
fi
artifact=$(realpath -e -- "$1")
report=$(realpath -m -- "$project_dir/build/verification")
if [[ $# -ge 2 ]]; then
    report=$(realpath -m -- "$2")
fi
if [[ $# -eq 3 ]]; then
    if [[ "$3" != baseline ]]; then
        echo "Unknown test mode: $3" >&2
        exit 2
    fi
    export DRMAP_SMOKE_BASELINE=1
else
    export DRMAP_SMOKE_BASELINE=0
fi

# Reuse a Linux-side work directory to keep the client classpath off a WSL-mounted drive.
project_key=$(printf '%s' "$project_dir" | sha256sum | cut -c1-16)
scratch="$HOME/.cache/dungeonrealms-map-smoke/$project_key"
mkdir -p -- "$scratch" "$report"
exec 9>"$scratch/run.lock"
flock 9
cp -- "$tool_dir/build.gradle" "$tool_dir/settings.gradle" "$project_dir/gradle.properties" "$scratch/"
export DRMAP_SMOKE_SOURCE="$tool_dir"
cp -- "$tool_dir/fixtures/impa-stale-state.json" "$scratch/seed-state.json"
cp -- "$artifact" "$scratch/tested-map-mod.jar"
export DRMAP_SMOKE_ARTIFACT="$scratch/tested-map-mod.jar"
sha256sum "$DRMAP_SMOKE_ARTIFACT" | cut -d ' ' -f 1 > "$report/tested-jar.sha256"
# Optional compatibility mod from an explicit path. The launcher profile stays unchanged.
if [[ -v DRMAP_SMOKE_EXTRA_MOD && -n "$DRMAP_SMOKE_EXTRA_MOD" ]]; then
    extra=$(realpath -e -- "$DRMAP_SMOKE_EXTRA_MOD")
    cp -- "$extra" "$scratch/compatibility-mod.jar"
    export DRMAP_SMOKE_EXTRA_MOD="$scratch/compatibility-mod.jar"
    sha256sum "$DRMAP_SMOKE_EXTRA_MOD" | cut -d ' ' -f 1 > "$report/tested-extra-mod.sha256"
fi

export SDL_VIDEO_DRIVER=x11
unset WAYLAND_DISPLAY
if [[ -f /usr/share/vulkan/icd.d/lvp_icd.json && ! -v VK_DRIVER_FILES ]]; then
    export VK_DRIVER_FILES=/usr/share/vulkan/icd.d/lvp_icd.json
fi

cd -- "$scratch"
log="$report/fabric-client-gametest.log"
status="$report/run-status.txt"
printf '%s\n' running > "$status"
trap 'result=$?; if (( result == 0 )); then printf "%s\n" passed; else printf "%s\n" failed; fi > "$status"' EXIT
: > "$log"
if [[ "$DRMAP_SMOKE_BASELINE" == 0 && -v DRMAP_SMOKE_PLAYER_POLICY ]]; then
    python3 "$tool_dir/verify_public_pack.py" "$DRMAP_SMOKE_ARTIFACT" \
        --player-policy "$DRMAP_SMOKE_PLAYER_POLICY" --source "$project_dir" | tee -a "$log"
fi
echo "Running isolated Fabric client. Log: $log"
result=0
xvfb-run -a -s "-screen 0 1440x900x24" \
    bash "$project_dir/gradlew" --max-workers=4 --console=plain runClientGameTest >> "$log" 2>&1 || result=$?
game_dir="$scratch/build/run/clientGameTest"
if [[ -d "$game_dir/screenshots" ]]; then
    shopt -s nullglob
    for shot in "$game_dir/screenshots/"*.png; do
        name=$(basename -- "$shot")
        cp -- "$shot" "$report/$(printf '%s' "$name" | cut -d '_' -f2-)"
    done
fi
if [[ "$result" != 0 ]]; then
    tail -n 60 "$log" >&2
    exit "$result"
fi
if [[ "$DRMAP_SMOKE_BASELINE" == 0 ]]; then
    python3 "$tool_dir/verify_saved_state.py" "$game_dir/config/dungeonrealmsmap/state.json" \
        "$scratch/seed-state.json" "$DRMAP_SMOKE_ARTIFACT" | tee -a "$log"
fi
echo "Fabric client verification passed. Screenshots: $report"
