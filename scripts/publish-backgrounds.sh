#!/usr/bin/env bash
# Upload 720p loops + stills + thumbs as GitHub Release assets.
# The TV downloads one file at a time from:
#   https://github.com/ohmrmedia/launchbox/releases/download/backgrounds-v1/<file>
#
# Requires: gh auth login  (token must be able to create releases)
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TAG="${1:-backgrounds-v1}"
DIR="$ROOT/media/backgrounds"
CATALOG="$ROOT/media/catalog.json"

if ! command -v gh >/dev/null; then
  echo "gh is not on PATH" >&2
  exit 2
fi
if [ ! -d "$DIR" ]; then
  echo "missing $DIR" >&2
  exit 2
fi

if gh release view "$TAG" >/dev/null 2>&1; then
  echo "Release $TAG exists — uploading assets"
  gh release upload "$TAG" "$DIR"/* --clobber
else
  echo "Creating release $TAG"
  gh release create "$TAG" "$DIR"/* \
    --title "Home backgrounds" \
    --notes "720p H.264 loops and stills for Launch Box. Catalog: media/catalog.json"
fi

if [ -f "$CATALOG" ]; then
  gh release upload "$TAG" "$CATALOG" --clobber
fi
echo "Done. Boxes pick this up via HomeBackground.catalogUrl / item.url"
