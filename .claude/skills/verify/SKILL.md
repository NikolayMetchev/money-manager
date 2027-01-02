---
name: verify
description: Verify a change by driving the real Compose Desktop app on an isolated nested X display, clicking through it with java.awt.Robot, and capturing screenshots as evidence.
---

# Verify (money-manager, JVM desktop GUI)

The host session is Wayland with no xdotool/ydotool/wtype and no Xvfb — but `Xwayland` is
installed, so run a **rootful nested X server** hosted by the user's compositor. Robot events
sent to the nested display stay inside it (they never touch the user's real pointer).

## Recipe

```bash
# A new folder for each run, so that no -wal or -shm file of an earlier database is beside the copy
W=$(mktemp -d <scratchpad>/verify.XXXXXX) && mkdir $W/home && echo $W

# 1. A scratch database with every feature in it (//tools/sample-db:empty_db is one with nothing in it).
#    Go on only if this succeeds: without the copy the app would make an empty database there.
bazel build --config=rbe --remote_download_outputs=toplevel //tools/sample-db:sample_db //app/main/jvm:app &&
  cp bazel-bin/tools/sample-db/sample.db $W/sample.db && chmod u+w $W/sample.db && echo ready

# 2. Nested X display (opens one contained window on the user's screen). If it stops with "already active" in the log,
#    another session has this number: take another.
Xwayland :19 -geometry 1600x1000 -decorate -retro > $W/x.log 2>&1 &
XWAYLAND_PID=$!
until sleep 1; ! kill -0 $XWAYLAND_PID || DISPLAY=:19 xrandr > /dev/null 2>&1; do :; done
kill -0 $XWAYLAND_PID || cat $W/x.log   # it stopped, so don't go on
DISPLAY=:19 xrandr --output XWAYLAND0 --mode 1920x1080   # it ignores -geometry; again if a screenshot comes out smaller

# 3. Launch the app in it, with a home of its own so that its settings and logs aren't the user's
DISPLAY=:19 bazel-bin/app/main/jvm/app --jvm_flag=-Duser.home=$W/home --db $W/sample.db > $W/app.log 2>&1 &
APP_PID=$!

# 4. Screenshot (ImageMagick `import` works against the nested server; no WM needed)
DISPLAY=:19 import -window root $W/shot.png
# Poll for content: identify -format '%k' $W/shot.png  → >300 unique colors means the window painted, not only the splash

# 5. Drive clicks with a java.awt.Robot one-file driver (java runs .java sources directly)
DISPLAY=:19 java Drive.java click X Y     # also: type TEXT | scroll N
```

`Drive.java`: Robot with `setAutoDelay(40)`. A quick click can silently not land, so click slowly: move, 300ms, nudge 2px,
300ms, move back, 300ms, press, 150ms, release. Write it to the scratchpad, not the repo.

Read each screenshot before clicking — compute coordinates from the image (scale is 1:1 on
the nested display).

## Gotchas

- Without `--db` the app opens the **user's real last-used database**, and without its own `user.home` it writes to the
  user's settings and logs. Always pass both.
- `--db` must be the first argument. `bazel run` needs `--` before it, but the binary started directly must not have one:
  it would take `--` and `--db` for files to import, and fail with "--db (No such file or directory)".
- What the app did is in `$W/home/.moneymanager/logs`, and `sqlite3 -readonly $W/sample.db` shows what it saved.
- `xset` is not installed; test the server with `import` or `pgrep -f 'Xwayland :19'` instead.
- Cleanup: `kill $APP_PID` (or close the app window — either exits cleanly), then
  `kill $XWAYLAND_PID`. Kill the captured PIDs, not by pattern, to avoid hitting the user's
  own `Xwayland :1` session process.
- Don't start the GUI while a full `bazel build //...` is running — `bazel run` waits for the Bazel
  server's lock until the build finishes.
