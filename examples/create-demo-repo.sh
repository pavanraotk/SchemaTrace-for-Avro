#!/usr/bin/env bash
# Creates a separate Git repository with a realistic schema history, for trying SchemaTrace or any other tool.
# Usage: examples/create-demo-repo.sh <new folder>
set -euo pipefail

if [ $# -ne 1 ]; then
  echo "Usage: $0 <new folder>" >&2
  exit 64
fi
if [ -e "$1" ]; then
  echo "$1 already exists. Choose a new folder; nothing was changed." >&2
  exit 1
fi

source_dir="$(cd "$(dirname "$0")/payments" && pwd)"
mkdir -p "$1"
cd "$1"
schema=src/main/avro/PaymentSettled.avsc
mkdir -p src/main/avro

demo_git() {
  git -c user.name="SchemaTrace Demo" -c user.email=demo@example.invalid \
    -c commit.gpgsign=false -c tag.gpgsign=false -c core.autocrlf=false -c core.hooksPath=/dev/null "$@"
}

release() {
  cp "$source_dir/history/$1.avsc" "$schema"
  demo_git add "$schema"
  demo_git commit --quiet -m "$2"
  demo_git tag "$1"
}

demo_git init --quiet
demo_git symbolic-ref HEAD refs/heads/main
release v1 "Publish PaymentSettled"
release v2 "Add the payment channel"
release v3 "Default the currency to NZD"
release v4 "Add an optional reference"

# Proposed changes, kept out of the history.
cp -R "$source_dir/changes" proposed-changes
echo "/proposed-changes/" >> .git/info/exclude

echo "Created $(pwd) with tags v1 to v4."
