#!/usr/bin/env bash
set -euo pipefail

tag=${GITHUB_REF_NAME:?Missing release tag}
jar=build/libs/IntaveLoader.jar

if [[ ! "$tag" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ || "${GITHUB_REF:-}" != "refs/tags/$tag" ]]; then
  echo "Expected a numeric release tag such as 1.0.3." >&2
  exit 1
fi

descriptor=$(unzip -p "$jar" plugin.yml | tr -d '\r')
if ! grep -Fxq "version: \"$tag\"" <<< "$descriptor"; then
  echo "The version in $jar does not match tag $tag." >&2
  exit 1
fi

gh release create "$tag" "$jar" --repo "$GITHUB_REPOSITORY" \
  --verify-tag --title "$tag" --notes-from-tag
