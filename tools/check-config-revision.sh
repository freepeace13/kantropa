#!/usr/bin/env bash
# Fails if config/youtube.json changed since a commit and its revision didn't go up: phones ignore such a file.
# Usage: tools/check-config-revision.sh <commit>
set -euo pipefail
file=config/youtube.json
new=$(jq -er .revision "$file")
if ! git cat-file -e "$1:$file" 2>/dev/null; then echo "$file is new, revision $new"; exit 0; fi
if git diff --quiet "$1" -- "$file"; then echo "$file didn't change"; exit 0; fi
old=$(git show "$1:$file" | jq -er .revision)
if [ "$new" -le "$old" ]; then
  echo "::error file=$file::The file changed, so its revision must be higher than $old, but it is $new"
  exit 1
fi
echo "revision $old -> $new"
