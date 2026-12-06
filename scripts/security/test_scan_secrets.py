import contextlib
import io
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

import scan_secrets as scanner


class SecretScanTest(unittest.TestCase):
    def test_formats_and_placeholders(self):
        for value in ("sk-" + "x" * 40, "sk-proj-" + "y" * 80,
                      "ghp_" + "z" * 36, "AKIA" + "A" * 16,
                      "-----BEGIN " + "PRIVATE KEY-----"):
            self.assertTrue(scanner.findings(value.encode()))
        self.assertFalse(scanner.findings(b"sk-REDACTED ${PAMS_AGENT_API_KEY}"))

    def test_tracked_docs_and_intermediate_commits(self):
        original = Path.cwd()
        with tempfile.TemporaryDirectory() as directory:
            try:
                os.chdir(directory)
                def git(*args):
                    return subprocess.check_output(["git", *args], stderr=subprocess.DEVNULL)
                git("init")
                git("config", "user.email", "test@example.invalid")
                git("config", "user.name", "Secret scan test")
                path = Path("audit.md")
                path.write_text("safe")
                git("add", ".")
                git("commit", "-m", "base")
                base = git("rev-parse", "HEAD").decode().strip()
                value = "sk-" + "q" * 40
                path.write_text(value)
                self.assertEqual(len(scanner.scan_worktree(Path.cwd())), 1)
                git("commit", "-am", "unsafe fixture")
                path.write_text("redacted")
                git("commit", "-am", "remove fixture")
                self.assertFalse(scanner.scan_worktree(Path.cwd()))
                result = scanner.scan_commits(base)
                self.assertEqual(len(result), 1)
                self.assertNotIn(value, str(result))
                with contextlib.redirect_stdout(io.StringIO()) as output:
                    for item in result:
                        print(item)
                self.assertNotIn(value, output.getvalue())
            finally:
                os.chdir(original)


if __name__ == "__main__":
    unittest.main()
