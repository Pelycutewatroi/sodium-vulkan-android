"""Extract the actual direct methods into a bounded, isolated Java driver."""
import argparse
import os
from pathlib import Path
import platform
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
CHUNK = Path("src/main/java/net/vulkanmod/render/chunk")
BASE = "fa1e3171ff815dce4aee56a83d1957e1b044b2a5"


def extract(test):
    def source(name, old=False):
        path = CHUNK / name
        if old:
            return subprocess.check_output(["git", "show", f"{BASE}:{path}"], cwd=ROOT, text=True)
        return (ROOT / path).read_text()

    driver = (HERE / "DirectCheck.java.in").read_text()
    for file, decl in [("buffer/DrawParametersBuffer.java", "public abstract class DrawParametersBuffer"),
                       ("util/StaticQueue.java", "public class StaticQueue")]:
        src = source(file)
        if src != source(file, True):
            raise ValueError(f"{file} changed since {BASE}")
        nested = "static " + src[src.index(decl):].replace("@NotNull", "")
        driver = driver.replace("// @" + decl.split()[-1], nested)

    for name in ("Baseline", "Candidate"):
        old = name == "Baseline"
        src = source("buffer/DrawBuffers.java", old)
        start = "public void buildDrawBatchesDirect" if old else "private static volatile boolean directOpaqueRuns"
        body = src[src.index(start):src.index("public void bindBuffers(")].rstrip()
        if not old:
            lo = body.index("            if (directOpaqueRuns &&")
            hi = body.index("            for (int j = 0;", body.index("                return;", lo))
            plain = body[body.index("public void buildDrawBatchesDirect"):lo] + body[hi:]
            plain = plain[:plain.index("    private static void drawOpaqueRuns")] + plain[plain.index("    private int getMask"):]
            if plain != original:
                raise ValueError("Unexpected change to OFF or fallback paths")
        else:
            original = body
        if test:
            # Only functional tests can inject unreachable masks. No test branch in timing code.
            target = "final int secX = section.xOffset;"
            if body.count(target) != 1:
                raise ValueError("Unexpected getMask")
            body = body.replace(target, "if (section.mask >= 0) return section.mask;\n        " + target)
        driver = driver.replace("// @" + name, body)
    if "// @" in driver:
        raise ValueError("Missing source fragment")
    return driver


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=["source", "test", "bench"])
    mode = parser.parse_args().mode
    if mode == "source":
        for test in (False, True):
            extract(test)
        print("Both driver sources extracted. OFF bodies match " + BASE)
        return
    java = Path(os.environ["JAVA_HOME"]) / "bin"
    cp = os.environ["LWJGL_CP"]
    if mode == "bench" and platform.machine() not in {"aarch64", "arm64"}:
        raise RuntimeError("Run measurements on the target ARM64 only")
    with tempfile.TemporaryDirectory(prefix="direct-check-") as tmp:
        Path(tmp, "DirectCheck.java").write_text(extract(mode == "test"))
        def run(args, limit):
            affinity = os.environ.get("SV_CPU_AFFINITY", "6,7" if mode == "bench" else "")
            prefix = ["taskset", "-c", affinity] if affinity else []
            subprocess.run([*prefix, *args], cwd=tmp, check=True, timeout=limit)
        run([java / "javac", "-J-XX:ActiveProcessorCount=2", "-proc:none", "-cp", cp, "DirectCheck.java"], 45)
        run([java / "java", "-XX:ActiveProcessorCount=2", "-Xms64m", "-Xmx128m", "-cp",
             "." + os.pathsep + cp, "DirectCheck", mode], 120)


if __name__ == "__main__":
    main()
