#!/usr/bin/env bash
set -euo pipefail

tag=${RELEASE_TAG:?Missing release tag}
jar=build/libs/IntaveLoader.jar

if [[ ! "$tag" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "Expected a numeric release tag such as 1.0.3." >&2
  exit 1
fi

if [[ "$(git rev-parse --verify "refs/tags/$tag^{commit}")" != "${BUILD_COMMIT:?Missing build commit}" ]]; then
  echo "Tag $tag does not point to the tested commit." >&2
  exit 1
fi

descriptor=$(unzip -p "$jar" plugin.yml | tr -d '\r')
if ! grep -Fxq "version: \"$tag\"" <<< "$descriptor"; then
  echo "The version in $jar does not match tag $tag." >&2
  exit 1
fi

gh release create "$tag" "$jar" --verify-tag --title "$tag" --notes-from-tag
