import hashlib
import json
from pathlib import Path
from zipfile import ZipFile


def property_value(name):
    for line in Path("gradle.properties").read_text().splitlines():
        key, separator, value = line.partition("=")
        if separator and key.strip() == name:
            return value.strip()
    raise ValueError(f"Missing Gradle property {name}")


version = property_value("mod_version")
minecraft = property_value("minecraft_version")
archive_base = property_value("archives_base_name")
jars = sorted(p for p in Path("build/libs").glob("*.jar") if not p.name.endswith("-sources.jar"))
expected_name = f"{archive_base}-{version}.jar"
if len(jars) != 1 or jars[0].name != expected_name:
    raise SystemExit(f"Expected exactly {expected_name}; found {jars}")

jar = jars[0]
required = {
    "net/vulkanmod/render/vertex/QuadSorter.class",
    "net/vulkanmod/render/vertex/CompactQuadSortState.class",
    "net/vulkanmod/render/util/QuadSortWorkspace.class",
    "net/vulkanmod/render/util/SortUtil.class",
    "net/vulkanmod/render/chunk/buffer/AreaBuffer.class",
    "net/vulkanmod/render/chunk/buffer/FrameIndirectBuffers.class",
    "net/vulkanmod/render/chunk/build/PaletteCopy.class",
    "assets/vulkanmod/lang/en_us.json",
    "assets/vulkanmod/lang/vi_vn.json",
    "arm64/org/lwjgl/shaderc/libshaderc.so",
    "arm64/org/lwjgl/vma/liblwjgl_vma.so",
}
with ZipFile(jar) as z:
    corrupt = z.testzip()
    if corrupt is not None:
        raise SystemExit(f"ZIP CRC failed: {corrupt}")
    metadata = json.loads(z.read("fabric.mod.json"))
    if (metadata["id"], metadata["version"], metadata["depends"]["minecraft"]) != (
        "vulkanmod", version, minecraft
    ):
        raise SystemExit("Unexpected Fabric mod ID, version or Minecraft dependency")
    required.update(entry["file"] for entry in metadata["jars"])
    missing = required.difference(z.namelist())
    if missing:
        raise SystemExit(f"Missing JAR entries: {sorted(missing)}")
    for native in sorted(path for path in required if path.startswith("arm64/")):
        with z.open(native) as f:
            header = f.read(20)
        if header[:6] != b"\x7fELF\x02\x01" or int.from_bytes(header[18:20], "little") != 183:
            raise SystemExit(f"Expected ELF64 AArch64 native: {native}")

with jar.open("rb") as f:
    digest = hashlib.file_digest(f, "sha256").hexdigest()
print(f"{jar.name}: {jar.stat().st_size} bytes")
print(f"SHA-256 {digest}")
