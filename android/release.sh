#!/usr/bin/env bash
# Stage exactly one locally signed APK for the GitHub release job. Main stays source-only.
set -euo pipefail
cd "$(dirname "$0")/.."
code=${1:?Usage: android/release.sh BUILD_NUMBER [--publish]}
[[ $code =~ ^[1-9][0-9]{0,8}$ ]] || exit 2
apk="private/android-release/Rangebook-$code.apk"
tag=$(python3 android/check_release.py "$apk")
[[ $tag == *"-b$code" ]] || exit 2
echo "Ready for $tag"
[[ ${2:-} == --publish ]] || exit 0
[[ $(git remote get-url --push origin) == git@github.com:flashdancee/Rangebook.git ]]
[[ $(git branch --show-current) == main && -z $(git status --porcelain) ]]
base=$(git rev-parse HEAD)
[[ $(git ls-remote origin refs/heads/main | cut -f1) == "$base" ]] || { echo 'Push the tested source to main first.'; exit 1; }
ref=refs/heads/codex/publish-android-b$code
[[ -z $(git ls-remote origin "$ref" "refs/tags/$tag") ]] || { echo 'Build already staged or published.'; exit 1; }
(
    staging=$(mktemp -d)
    export GIT_INDEX_FILE="$staging/index"
    trap 'rm -f -- "$GIT_INDEX_FILE"; rmdir "$(dirname "$GIT_INDEX_FILE")"' EXIT
    git read-tree "$base"
    git update-index --add --cacheinfo 100644,"$(git hash-object -w "$apk")",dist/Rangebook.apk
    stage=$(git -c user.name=Rangebook -c user.email=rangebook@users.noreply.github.com \
        commit-tree "$(git write-tree)" -p "$base" -m "Stage signed $tag for GitHub Releases")
    git push --atomic origin "$base:refs/tags/$tag" "$stage:$ref"
    echo "After verifying the release, remove only this temporary ref with"
    echo "git push --force-with-lease=$ref:$stage origin :$ref"
)
