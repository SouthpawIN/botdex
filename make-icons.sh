#!/usr/bin/env bash
set -euo pipefail
SRC="$HOME/.hermes/cache/scratch/apk/icons/res/drawable-nodpi-v4/ic_launcher_nous_foreground.png"
APP="$HOME/.hermes/va/app"
OUT="$APP/res"
mkdir -p "$OUT"/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}-v4 "$OUT"/mipmap-anydpi-v26 "$OUT"/drawable
T=$(mktemp -d)

# --- badge: dark tile, accent VA
magick -size 300x300 xc:none -fill '#15181c' -draw 'roundrectangle 0,0,299,299,70,70' "$T/badge.png"
magick "$T/badge.png" -font DejaVu-Sans-Bold -pointsize 148 -fill '#d4634d' -gravity center \
    -annotate +0-4 'VA' "$T/badge_va.png"

# --- master legacy icon: white rounded square + logo + badge (1024)
magick -size 1024x1024 xc:none -fill white -draw 'roundrectangle 0,0,1023,1023,230,230' "$T/bg.png"
magick "$T/bg.png" \( "$SRC" -resize 1024x1024 \) -composite \
    "$T/badge_va.png" -geometry +686+686 -composite "$T/master.png"

for d in mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192; do
  n=${d%%:*}; s=${d##*:}
  magick "$T/master.png" -resize ${s}x${s} "$OUT/mipmap-$n-v4/ic_launcher.png"
done

# --- adaptive: solid bg + foreground with logo inside the 66% safe zone
cat > "$OUT/drawable/ic_va_bg.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#FFFFFF"/>
</shape>
XML
magick -size 432x432 xc:none \
    \( "$SRC" -resize 286x286 \) -gravity center -geometry +0-8 -composite \
    \( "$T/badge_va.png" -resize 118x118 \) -gravity southeast -geometry +62+62 -composite \
    "$OUT/drawable/ic_va_fg.png"

cat > "$OUT/mipmap-anydpi-v26/ic_launcher.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_va_bg"/>
    <foreground android:drawable="@drawable/ic_va_fg"/>
</adaptive-icon>
XML

# --- preview strip so it can be eyeballed
magick "$T/master.png" -resize 256x256 "$T/a.png"
magick "$OUT/mipmap-mdpi-v4/ic_launcher.png" -resize 256x256 "$T/b.png"
magick "$OUT/drawable/ic_va_fg.png" -background '#888888' -flatten -resize 256x256 "$T/c.png"
magick "$T/a.png" "$T/b.png" "$T/c.png" +append "${PREVIEW:-$T}/va_icon_preview.png"
rm -rf "$T"
echo ICONS_DONE
ls -la "$OUT"/mipmap-xxxhdpi-v4 "$OUT"/drawable
