#!/bin/sh
# The phone check after every install (docs/development.md §The phone),
# read-only: nothing on the phone is changed, nothing is tapped, and nothing it prints is a task's,
# an event's or a person's words.
#
#   scripts/phone-check.sh
#
# The version and when it was installed; the accessibility services enabled and bound, the focus
# service among them; the calendar written to (the app's events ahead, the deadlines' and your events, and
# stray copies in its words); crashes since the install; what's in front; the stores' sizes beside
# the last run's (kept in the git-ignored private/phone-check-last.txt). adb's one device, or
# ANDROID_SERIAL's. Exits 1 if the focus service isn't enabled, a service enabled isn't bound or one
# has gone from the list since the last run (kept in private/phone-check-services.txt), the app crashed
# since its install (in the crash log or its own records), the calendar holds stray copies of the app's events, a store has
# gone since the last run, or the crash log, the bound services, the calendar or the stores couldn't be
# read: a check that didn't happen isn't a clean one. Exits 2 if adb sees no phone.
export MSYS_NO_PATHCONV=1
PKG=com.thomaswcode.decrastination
ROOT=$(git rev-parse --show-toplevel 2>/dev/null || pwd)
FAILED=0
adb get-state >/dev/null 2>&1 || { echo "No phone: adb sees no device"; exit 2; }

echo "== Version"
adb shell dumpsys package $PKG | grep -m2 -E "versionName|lastUpdateTime" | tr -d '\r' | sed 's/^ */  /'
INSTALLED=$(adb shell dumpsys package $PKG | grep -m1 lastUpdateTime | tr -d '\r' | sed 's/.*lastUpdateTime=//')

echo "== Accessibility"
# Each as package/package.Class: either list may name one as package/.Class.
full() { sed -E 's#^([^/]+)/\.#\1/\1.#'; }
ENABLED=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r' | tr ':' '\n' | grep . | full)
# The bound list runs over several lines, from "Bound services:" to "Enabled services:", each entry
# Service[label=..., id=package/.Class, ...] (Android 16's dump).
BOUNDLIST=$(adb shell dumpsys accessibility | tr -d '\r' | awk '/Bound services:/ { p = 1 } p && /Enabled services:/ { exit } p')
BOUND=$(echo "$BOUNDLIST" | grep -o "id=[^,]*" | sed 's/^id=//' | full)
echo "  enabled $(echo "$ENABLED" | grep -c .), bound $(echo "$BOUND" | grep -c .)"
echo "$ENABLED" | grep -qx "$PKG/$PKG.block.FocusService" && echo "  the focus service is enabled" || { echo "  THE FOCUS SERVICE ISN'T ENABLED"; FAILED=1; }
if [ -z "$BOUND" ] && echo "$BOUNDLIST" | grep -q "Service\["; then
  # Services bound, but a dump that doesn't name them: said as such, not as each unbound.
  echo "  CAN'T READ WHICH SERVICES ARE BOUND: this build's dump doesn't name them"
  FAILED=1
else
  for s in $ENABLED; do
    if echo "$BOUND" | grep -qx "$s"; then echo "  bound    $s"; else echo "  UNBOUND  $s"; FAILED=1; fi
  done
  echo "$BOUND" | grep -qx "$PKG/$PKG.block.FocusService" && echo "  the focus service is bound" || { echo "  THE FOCUS SERVICE ISN'T BOUND"; FAILED=1; }
fi
# A service on the last run's list that isn't enabled now was dropped (Android drops one that crashes as
# it connects, without a word): said, and that list kept as evidence until it's settled.
SERVICES="$ROOT/private/phone-check-services.txt"
GONE_S=$( [ -f "$SERVICES" ] && while read -r s; do echo "$ENABLED" | grep -qx "$s" || echo "$s"; done < "$SERVICES" )
if [ -n "$GONE_S" ]; then
  echo "$GONE_S" | sed 's/^/  GONE FROM THE ENABLED LIST SINCE THE LAST RUN: /'
  echo "  (if that's meant, delete private/phone-check-services.txt)"
  FAILED=1
elif [ -d "$ROOT/private" ] && [ -n "$ENABLED" ]; then
  echo "$ENABLED" > "$SERVICES"
fi

echo "== Calendar"
if python -I -c 'import json' >/dev/null 2>&1; then
  PYTHON=python
elif python3 -I -c 'import json' >/dev/null 2>&1; then
  PYTHON=python3
else
  echo "  CAN'T RUN PYTHON: install Python 3 on this PC to check the calendar"
  exit 1
fi
# exec-out can pass run-as's error on as if it were the file. Only a settings object with
# a missing or null id means no calendar. A failed read must fail the check.
READ=0
if SETTINGS=$(adb exec-out run-as $PKG cat files/settings.json 2>/dev/null) &&
   CAL=$(printf '%s' "$SETTINGS" | "$PYTHON" -I -c '
import json, sys
settings = json.load(sys.stdin.buffer)
calendar = settings.get("calendarWriteId")
if calendar is not None:
    if type(calendar) is not int or not 0 <= calendar < 2**63:
        sys.exit(1)
    sys.stdout.write(str(calendar))
' 2>/dev/null); then
  READ=1
fi
unset SETTINGS
# The query's rows, read only once it's known to have run: the content command prints a provider's
# error to stderr alone and still exits 0, and it prints "No result found." when there are no rows, so
# anything on stderr, or nothing at all, is a query that failed.
QERR=$(mktemp)
NOW=$(($(date +%s) * 1000))
if [ "$READ" = 0 ]; then
  echo "  CAN'T READ THE SETTINGS: the calendar wasn't checked"
  FAILED=1
elif [ -z "$CAL" ]; then
  echo "  no calendar written to"
elif ! ROWS=$(adb shell content query --uri content://com.android.calendar/events --projection dtstart:dtend:customAppPackage:description --where "\"calendar_id=$CAL AND deleted=0 AND dtend>$NOW\"" 2>"$QERR") || [ -s "$QERR" ] || [ -z "$ROWS" ]; then
  echo "  CAN'T READ THE CALENDAR (its query failed): its events weren't checked"
  FAILED=1
else
  echo "$ROWS" | tr -d '\r' | awk -v pkg="$PKG" '
    /^Row:/ {
      app = ($0 ~ ("customAppPackage=" pkg ","))
      desc = $0; sub(/.*description=/, "", desc)
      if (app) ours++
      else if (desc ~ /^(Teams|Power Planner|Anki|Gmail|Yours)\. / || desc == "A break outside.") copies++
      else others++
    }
    END {
      printf "  the app'"'"'s events ahead %d (the deadlines'"'"', D-174, and your events, D-187)\n", ours
      printf "  copies in its words without its package %d; other events %d\n", copies, others
      if (copies > 0) { print "  STRAY COPIES IN THE CALENDAR: events in its words without its package"; exit 1 }
    }' || FAILED=1
fi
rm -f "$QERR"

echo "== Crashes since the install ($INSTALLED)"
# The crash buffer from the install on: one an earlier build left there isn't this build's. A crash
# log that can't be read is a check that didn't happen, not a clean one.
if [ -n "$INSTALLED" ]; then
  CRASHLOG=$(adb logcat -d -b crash -t "$INSTALLED.000" 2>&1) || { echo "  CAN'T READ THE CRASH LOG (logcat failed)"; FAILED=1; }
else
  CRASHLOG=$(adb logcat -d -b crash 2>&1) || { echo "  CAN'T READ THE CRASH LOG (logcat failed)"; FAILED=1; }
fi
CRASHES=$(echo "$CRASHLOG" | grep -A1 "FATAL EXCEPTION" | grep -c "Process: $PKG")
echo "  in the crash log: $CRASHES"
adb exec-out run-as $PKG sh -c 'ls -l files/crashes 2>/dev/null' | tr -d '\r' | awk 'NR > 1 { print "  kept by the app: " $6 " " $7 " " $8 }'
# The app's own records (data/Crashes.kt) outlast the crash buffer turning over: one from after the
# install is this build's. Without the install's time, every record counts.
SINCE=$(date -d "$INSTALLED" +%s 2>/dev/null || echo 0)
# Said in the output, as exec-out passes on no exit status: NONE, no folder (the app makes it only with a crash's
# record), a pass; READ, its records' times follow; neither, the folder couldn't be read, which isn't all well.
RECORDS=$(adb exec-out run-as $PKG sh -c 'if [ ! -e files/crashes ]; then echo NONE; elif ls files/crashes >/dev/null 2>&1; then echo READ; stat -c %Y files/crashes/* 2>/dev/null; fi' | tr -d '\r')
case "$RECORDS" in
  NONE*|READ*)
    KEPT=$(echo "$RECORDS" | awk -v since="$SINCE" 'NR > 1 && $1 ~ /^[0-9]+$/ && $1 >= since' | grep -c .)
    echo "  the app's own records since the install: $KEPT" ;;
  *)
    KEPT=unread
    echo "  CAN'T READ the app's own crash records" ;;
esac
[ "$CRASHES" = "0" ] && [ "$KEPT" = "0" ] || FAILED=1

echo "== In front"
adb shell dumpsys window | grep -m1 mCurrentFocus | tr -d '\r' | sed 's/.* u0 /  /; s/}$//'

echo "== Stores"
LAST="$ROOT/private/phone-check-last.txt"
# ls's lines for the stores alone: run-as's or ls's error, passed on by exec-out as output, isn't one.
SIZES=$(adb exec-out run-as $PKG sh -c 'ls -l files/*.json' | tr -d '\r' | awk '$NF ~ /\.json$/ && $5 ~ /^[0-9]+$/ { n = $NF; sub(/.*\//, "", n); print n, $5 }')
if [ -z "$SIZES" ]; then
  # The last run's sizes are kept, for the next run to compare with.
  echo "  CAN'T LIST THE STORES: their sizes weren't checked"
  FAILED=1
else
  # A store on the last run's list that isn't here now has gone: said, and that list kept as evidence
  # until it's settled.
  GONE=$( [ -f "$LAST" ] && cut -d' ' -f1 "$LAST" | while read -r n; do echo "$SIZES" | grep -q "^$n " || echo "$n"; done )
  if [ -n "$GONE" ]; then
    echo "  GONE SINCE THE LAST RUN: $(echo $GONE) (if that's meant, take its line out of private/phone-check-last.txt)"
    FAILED=1
  fi
  echo "$SIZES" | while read -r name size; do
    was=$( [ -f "$LAST" ] && grep "^$name " "$LAST" | cut -d' ' -f2 )
    if [ -n "$was" ]; then echo "  $name $size bytes (was $was)"; else echo "  $name $size bytes"; fi
  done
  [ -d "$ROOT/private" ] && [ -z "$GONE" ] && echo "$SIZES" > "$LAST"
fi

[ "$FAILED" = "0" ] && echo "== All well" || echo "== SOMETHING'S WRONG: see above"
exit $FAILED
