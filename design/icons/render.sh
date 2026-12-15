#!/bin/sh
# PNGs of the generated SVGs, for stores and directories. Needs Google Chrome. Rerun after python3 design/generate.py.
set -e
cd "$(dirname "$0")"
CHROME=${CHROME:-"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"}
mkdir -p png
render() { # svg size out
  "$CHROME" --headless --disable-gpu --hide-scrollbars --default-background-color=00000000 \
    --window-size="$2,$2" --screenshot="$PWD/png/$3" "file://$PWD/$1" 2>/dev/null
}
for n in app-icon app-icon-light; do # Chrome's window is 500 px at least: smaller sizes come from sips
  render $n.svg 1024 $n-1024.png
  for s in 512 256; do sips -Z $s png/$n-1024.png --out png/$n-$s.png >/dev/null; done
done
render mark.svg 512 mark-512.png
render mark-on-dark.svg 512 mark-on-dark-512.png
ls png
