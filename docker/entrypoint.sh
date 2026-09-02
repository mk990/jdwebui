#!/bin/sh
set -eu

mkdir -p /config
/opt/jdlocal/scripts/install.sh /config

exec /init "$@"
