#!/system/bin/sh
MODDIR=${0%/*}
INFO=/data/adb/modules/.ViPER4Android-RE-files
MODID=ViPER4Android-RE
LIBDIR=/system/vendor
MODPATH=/data/adb/modules/ViPER4Android-RE
if [ -f $INFO ]; then
  while read LINE; do
    if [ "$(echo -n $LINE | tail -c 1)" == "~" ]; then
      continue
    elif [ -f "$LINE~" ]; then
      mv -f $LINE~ $LINE
    else
      rm -f $LINE
      while true; do
        LINE=$(dirname $LINE)
        [ "$(ls -A $LINE 2>/dev/null)" ] && break 1 || rm -rf $LINE
      done
    fi
  done <$INFO
  rm -f $INFO
fi

