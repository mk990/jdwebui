#!/bin/sh
set -eu

mkdir -p /config
mkdir -p /config/cfg
cp -rn /defaults/cfg/. /config/cfg/
/opt/jdlocal/scripts/install.sh /config

exec /init "$@"
