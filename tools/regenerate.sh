#!/usr/bin/env bash
# Runs every generator of a committed Kotlin file. CI runs it and fails when a file changes, so a
# generator cannot stop working and a generated file cannot be edited by hand.
#
#     tools/regenerate.sh && git diff --exit-code
#
# The Node generators print what its ICU and V8 answer, so they need the exact release below.
set -euo pipefail
cd "$(dirname "$0")/.."

NODE_VERSION=v26.15.1
if [ "$(node --version)" != "$NODE_VERSION" ]; then
  echo "tools/regenerate.sh needs Node $NODE_VERSION, and this is $(node --version)" >&2
  exit 1
fi

python3 tools/unicode/generate_unicode_tables.py
python3 tools/unicode/generate_case_tables.py
python3 tools/unicode/generate_normalization_tables.py
node tools/unicode/generate-unicode-oracle.mjs .
node tools/intl/generate-en-us-number-data.mjs .
node tools/intl/generate-en-us-date-data.mjs .
node tools/dtoa/generate-v8-number-strings.mjs .
