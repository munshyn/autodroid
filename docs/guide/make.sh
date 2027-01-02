#!/bin/sh
# Makes Autodroid-guide.pdf from guide.html, with Microsoft Edge on Windows.
cd "$(dirname "$0")" && "/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe" --headless=new --disable-gpu --no-pdf-header-footer --user-data-dir="$(cygpath -m "${TMPDIR:-/tmp}")/guide-edge" --print-to-pdf="$(cygpath -m "$PWD")/Autodroid-guide.pdf" "file:///$(cygpath -m "$PWD")/guide.html"
