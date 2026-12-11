// G4 Shizuku S2+S3 (BLUEPRINT_V031 §3): shell input + headless
// restart executed in the Shizuku UserService process (shell uid
// 2000 / root 0). Same process as the S1 screencap — one binder,
// three capabilities: capture (G3), input (G4 S2), watchdog
// (G4 S3). Never throws across the binder: every method returns
// "" / false on any failure.
package com.sqcocbot.app;

interface IShellScreencap {
    // format: 0 = raw RGBA (fast, ~50-150ms @1080p), 1 = PNG (-p).
    // width/height: expected display size (raw stride validation).
    // Returns the written file path, or "" on any failure (never
    // throws across the binder).
    String capture(int format, int width, int height);

    // G4 S2: run one shell command (argv list) and return its
    // stdout (trimmed), or "" on failure / non-zero exit.
    // Used for `input tap/swipe`, `settings put/get global`.
    String exec(String[] argv);

    // G4 S3: is the app process alive? (pidof com.sqcocbot.app).
    // True when the watchdog should keep waiting.
    boolean pidAlive(String pkg);

    // G4 S3: restart the bot headlessly from the shell side.
    // Tries `am start-foreground-service`, falls back to plain
    // `am start-service`. Returns the command family that worked
    // ("fgs" | "service" | "") — "" on total failure.
    String restartHeadless(String pkg, String service);
}