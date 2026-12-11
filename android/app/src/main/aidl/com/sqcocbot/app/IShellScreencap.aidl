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
    // AGP aidl requires array direction (in) for Java String[] params.
    String exec(in String[] argv);

    // G4 fix #3: same command, but returns the EXIT CODE (0 = ok)
    // or -1 when the call itself failed — callers that must tell
    // "success with empty stdout" from "command failed" use this
    // (e.g. failed `input tap` -> a11y fallback, never a false ok).
    int execChecked(in String[] argv);

    // G4 S3: is the app process alive? (pidof com.sqcocbot.app).
    // True when the watchdog should keep waiting.
    boolean pidAlive(String pkg);

    // G4 S3: restart the bot headlessly from the shell side.
    // Tries `am start-service` (H1b primary, no fgsRequired), falls
    // back to `am start-foreground-service`. Returns the command
    // family that worked ("service" | "fgs" | "") — "" on failure.
    String restartHeadless(String pkg, String service);

    // H4 (BLUEPRINT_V032 §4): the shell-side watchdog loop (runs in
    // this UserService process — it SURVIVES an OEM kill of the app,
    // unlike the app-side WatchdogDriver). armWatchdog writes a
    // persistent disarm-file and starts the loop thread; user stop
    // writes the disarm file via disarmWatchdog; every loop tick
    // checks the persisted flag (a stopped bot is NEVER resurrected).
    void armWatchdog(String pkg, String service);

    // User-stop kill-switch: persists the disarm flag (survives app
    // restarts) and stops the loop. Idempotent.
    void disarmWatchdog();
}