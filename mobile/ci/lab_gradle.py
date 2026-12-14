"""Build LAB offline first; repair dependency cache only on resolution errors."""
import os
from pathlib import Path
import re
import subprocess
import time

TASKS = [":app:testDebugUnitTest", ":app:assembleDebug"]
RESOLUTION = re.compile(
    r"Could not (?:find|resolve|get resource|download)|"
    r"No cached (?:version|resource)|not available for offline mode|"
    r"Plugin .* was not found|status code (?:429|502|503|504)|"
    r"Too Many Requests|Read timed out|Connection reset|"
    r"Temporary failure in name resolution|UnknownHostException",
    re.I,
)
CODE_FAILURE = re.compile(
    r"^e: |^.*There were failing tests|^.*Compilation error|"
    r"^.*[0-9]+ tests completed, [1-9][0-9]* failed",
    re.M,
)


def resolution_failure(log):
    return bool(RESOLUTION.search(log)) and not CODE_FAILURE.search(log)


def build(offline, route, force=False):
    args = ["gradle", "--no-daemon", "--console=plain"]
    if offline:
        args.append("--offline")
    if force:
        args.append("--rerun-tasks")
    env = dict(os.environ, BOOM_CENTRAL_ROUTE=str(route))
    print(f"Gradle: offline={offline}, Central route={route}, rerun={force}", flush=True)
    proc = subprocess.Popen(args + TASKS, env=env, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, text=True, errors="replace")
    lines = []
    assert proc.stdout is not None
    for line in proc.stdout:
        print(line, end="", flush=True)
        lines.append(line)
    return proc.wait(), "".join(lines)


def run(build_fn=build, sleep=time.sleep):
    """Return True only when a repaired cache passes a real offline rebuild."""
    status, log = build_fn(True, 0)
    if status == 0:
        return False
    if not resolution_failure(log):
        raise RuntimeError("Offline compiler/test failure; no network retry")
    for route in (0, 1, 2):
        if route:
            sleep(15 * route)
        status, log = build_fn(False, route)
        if status == 0:
            # Same default repository ordering as the next CI run.
            # No up-to-date shortcut: prove test + assemble can run offline.
            verify, _ = build_fn(True, 0, True)
            if verify:
                raise RuntimeError("Online build succeeded but offline verification failed")
            return True
        if not resolution_failure(log):
            raise RuntimeError("Compiler/test failure; no network retry")
    raise RuntimeError("All configured Maven Central routes failed dependency resolution")


def main():
    warmed = run()
    if warmed:
        # Gradle docs: exclude transient lock files and gc.properties.
        home = Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle")))
        cache = home / "caches" / "modules-2"
        if not cache.is_dir():
            raise RuntimeError("Verified dependency cache missing")
        for path in cache.rglob("*"):
            if path.is_file() and (path.name.endswith(".lock") or path.name == "gc.properties"):
                path.unlink()
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
            out.write(f"cache_warmed={str(warmed).lower()}\n")
    print("LAB Gradle build verified; offline cache " + ("repaired" if warmed else "reused"))


if __name__ == "__main__":
    main()
