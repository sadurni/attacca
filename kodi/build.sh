#!/bin/bash
# Attacca TV for Kodi. Run in Linux (WSL is fine):
#   ./build.sh pi     the add-ons for a Raspberry Pi 1 (ARMv6, Kodi 18 "Leia"): build/pi/screensaver.attacca.tv
#                     and build/AttaccaTV-kodi.zip (O'rama, World, Art-tacca), build/AttaccaTV-kodi-remote.zip (the remote's window)
#   ./build.sh host   the painting and link on this computer (tests/host_test, needs EGL and GLES2 from Mesa)
#
# Needs (paths can be given in the environment):
#   KODI_DEVKIT  Kodi Leia's add-on headers: xbmc/addons/kodi-addon-dev-kit/include of the xbmc repository,
#                tag 18.9-Leia (a sparse clone is enough)
#   PI_TOOLS     an ARMv6 hard-float toolchain, e.g. arm-bcm2708/arm-rpi-4.9.3-linux-gnueabihf of the
#                raspberrypi/tools repository
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
KODI_DEVKIT="${KODI_DEVKIT:-$HOME/kodi-attacca/xbmc/xbmc/addons/kodi-addon-dev-kit/include}"
PI_TOOLS="${PI_TOOLS:-$HOME/kodi-attacca/rpitools/arm-bcm2708/arm-rpi-4.9.3-linux-gnueabihf}"
OUT="$HERE/build"
SOURCES=(link.cpp painter.cpp gles.cpp show.cpp world.cpp)
VERSION=0.2.0

version() { grep -m1 "define $1 " "$KODI_DEVKIT/kodi/versions.h" | sed 's/.*"\(.*\)".*/\1/'; }

case "${1:-pi}" in
host)
    mkdir -p "$OUT/host"
    gcc -std=c99 -O2 -c "$HERE/../wii/source/inflate.c" -o "$OUT/host/inflate.o"
    g++ -std=c++11 -O2 -Wall -I"$HERE/../wii/source" -o "$OUT/host/host_test" "$HERE/tests/host_test.cpp" "${SOURCES[@]/#/$HERE/src/}" "$OUT/host/inflate.o" -lEGL -lGLESv2 -lpthread
    echo "built $OUT/host/host_test"
    ;;
pi)
    # The GLES and KHR headers alone (the TV's own libraries give the functions, in Kodi's process).
    mkdir -p "$OUT/pi/include" "$OUT/pi/obj"
    cp -r /usr/include/GLES2 /usr/include/KHR "$OUT/pi/include/"
    CXX="$PI_TOOLS/bin/arm-linux-gnueabihf-g++"
    FLAGS=(-std=c++11 -O2 -Wall -fPIC -Wno-attributes -march=armv6zk -mfpu=vfp -mfloat-abi=hard -marm -I"$KODI_DEVKIT" -I"$OUT/pi/include" -I"$HERE/../wii/source")
    for s in "${SOURCES[@]}" addon.cpp; do
        "$CXX" "${FLAGS[@]}" -c "$HERE/src/$s" -o "$OUT/pi/obj/${s%.cpp}.o"
    done
    # The World's packed messages: the Wii's own small inflater (plain C).
    "$PI_TOOLS/bin/arm-linux-gnueabihf-gcc" -std=c99 -O2 -fPIC -march=armv6zk -mfpu=vfp -mfloat-abi=hard -marm         -c "$HERE/../wii/source/inflate.c" -o "$OUT/pi/obj/inflate.o"
    ADDON="$OUT/pi/screensaver.attacca.tv"
    rm -rf "$ADDON"
    mkdir -p "$ADDON"
    # The system's own C++ library, the one Kodi uses (a second copy inside, with its own unwinder, ended
    # Kodi on the Pi); built with an older compiler than the TV's, so its library has all this needs.
    # The GLES functions are left to Kodi's process.
    "$CXX" -shared -o "$ADDON/screensaver.attacca.tv.so" "$OUT"/pi/obj/*.o -lpthread
    "$PI_TOOLS/bin/arm-linux-gnueabihf-strip" --strip-debug "$ADDON/screensaver.attacca.tv.so"
    sed -e "s/@VERSION@/$VERSION/" -e "s/@MAIN@/$(version ADDON_GLOBAL_VERSION_MAIN)/" \
        -e "s/@GENERAL@/$(version ADDON_GLOBAL_VERSION_GENERAL)/" -e "s/@SCREENSAVER@/$(version ADDON_INSTANCE_VERSION_SCREENSAVER)/" \
        "$HERE/screensaver.attacca.tv/addon.xml.in" > "$ADDON/addon.xml"
    cp "$HERE/screensaver.attacca.tv/icon.png" "$HERE/screensaver.attacca.tv/fanart.jpg" "$HERE/../LICENSE" "$ADDON/" 2>/dev/null || true
    cp -r "$HERE/screensaver.attacca.tv/resources" "$ADDON/"
    (cd "$OUT/pi" && rm -f "$OUT/AttaccaTV-kodi.zip" && python3 -c "import shutil; shutil.make_archive('$OUT/AttaccaTV-kodi', 'zip', '.', 'screensaver.attacca.tv')")
    echo "built $ADDON and $OUT/AttaccaTV-kodi.zip"
    # The remote's window (Python, any device): its own zip.
    rm -rf "$OUT/script" && mkdir -p "$OUT/script"
    cp -r "$HERE/script.attacca.tv" "$OUT/script/"
    cp "$HERE/../LICENSE" "$OUT/script/script.attacca.tv/" 2>/dev/null || true
    find "$OUT/script" -name "__pycache__" -prune -exec rm -rf {} +
    (cd "$OUT/script" && rm -f "$OUT/AttaccaTV-kodi-remote.zip" && python3 -c "import shutil; shutil.make_archive('$OUT/AttaccaTV-kodi-remote', 'zip', '.', 'script.attacca.tv')")
    echo "built $OUT/AttaccaTV-kodi-remote.zip"
    ;;
*)
    echo "build.sh pi|host" >&2
    exit 2
    ;;
esac
