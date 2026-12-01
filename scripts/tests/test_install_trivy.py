import os
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "install-trivy.sh"


class InstallTrivyTest(unittest.TestCase):
    def test_rejects_unsupported_platform_without_network(self):
        with tempfile.TemporaryDirectory() as directory:
            wrapper = Path(directory) / "uname"
            wrapper.write_text('#!/bin/sh\nif [ "$1" = "-s" ]; then echo Plan9; else echo mips; fi\n')
            wrapper.chmod(0o755)
            result = subprocess.run(
                ["/bin/bash", str(SCRIPT), "v0.75.0", str(Path(directory) / "out")],
                env={**os.environ, "PATH": f"{directory}:/usr/bin:/bin"},
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(0, result.returncode)
            self.assertIn("Unsupported platform", result.stderr)

    def test_verifies_checksum_before_install(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            bin_dir = root / "bin"
            bin_dir.mkdir()
            (bin_dir / "curl").write_text(
                '#!/bin/sh\n'
                'out=""\n'
                'while [ "$#" -gt 0 ]; do\n'
                '  case "$1" in\n'
                '    -o) out=$2; shift 2 ;;\n'
                '    *) url=$1; shift ;;\n'
                '  esac\n'
                'done\n'
                'case "$url" in\n'
                '  *checksums.txt) printf "deadbeef  trivy_0.75.0_Linux-64bit.tar.gz\\n" > "$out" ;;\n'
                '  *) printf "payload" > "$out" ;;\n'
                'esac\n'
            )
            (bin_dir / "curl").chmod(0o755)
            (bin_dir / "uname").write_text(
                '#!/bin/sh\nif [ "$1" = "-s" ]; then echo Linux; else echo x86_64; fi\n'
            )
            (bin_dir / "uname").chmod(0o755)
            (bin_dir / "sha256sum").write_text(
                '#!/bin/sh\necho "cafebabe  $1"\n'
            )
            (bin_dir / "sha256sum").chmod(0o755)
            result = subprocess.run(
                ["/bin/bash", str(SCRIPT), "v0.75.0", str(root / "out")],
                env={**os.environ, "PATH": f"{bin_dir}:/usr/bin:/bin"},
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(0, result.returncode)
            self.assertIn("checksum mismatch", result.stderr)


if __name__ == "__main__":
    unittest.main()
