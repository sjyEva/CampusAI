"""Install the SDLC skills that team members obtain directly from upstream."""

from pathlib import Path
import shutil
from tempfile import TemporaryDirectory
from urllib.request import urlopen
from zipfile import ZipFile


REVISION = "9fb0b3ab955ab88142fea55ff51ebb0d89f69a1c"
ARCHIVE_URL = (
    "https://codeload.github.com/mengxiangjialong/enterprise-grade-skill/zip/"
    + REVISION
)
SKILL_NAMES = (
    "requirements-analysis",
    "product-design",
    "architecture-design",
    "database-design",
    "api-design",
    "development",
    "testing",
    "release",
    "documentation",
    "performance-optimization",
)


def install():
    skills_dir = Path(__file__).resolve().parents[1] / ".agents" / "skills"
    skills_dir.mkdir(parents=True, exist_ok=True)
    pending = []
    for name in SKILL_NAMES:
        target = skills_dir / name
        if (target / "SKILL.md").is_file():
            print(f"Already installed: {name}")
        elif target.exists() or target.is_symlink():
            raise RuntimeError(f"Existing path lacks SKILL.md: {target}")
        else:
            pending.append(name)

    if not pending:
        return

    with TemporaryDirectory(dir=skills_dir.parent) as temporary:
        staging = Path(temporary)
        archive_path = staging / "enterprise-grade-skill.zip"
        with urlopen(ARCHIVE_URL, timeout=30) as response, archive_path.open("wb") as archive:
            shutil.copyfileobj(response, archive)

        prefix = f"enterprise-grade-skill-{REVISION}/"
        with ZipFile(archive_path) as archive:
            members = [
                item for item in archive.infolist()
                if item.filename.startswith(tuple(prefix + name + "/" for name in pending))
            ]
            archive.extractall(staging, members)
        unpacked = staging / prefix
        for name in pending:
            if not (unpacked / name / "SKILL.md").is_file():
                raise RuntimeError(f"Missing SKILL.md in upstream archive: {name}")

        for name in pending:
            target = skills_dir / name
            if target.exists() or target.is_symlink():
                raise RuntimeError(f"Destination appeared during installation: {target}")
            (unpacked / name).rename(target)
            print(f"Installed: {name}")


if __name__ == "__main__":
    install()
