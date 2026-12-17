"""Run from the repository root with python -B -m unittest tools.test_verify_update."""
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from tools import verify_update as verify


def metadata(package=verify.GECKO, version=2, abi="arm64-v8a"):
    return (f"package: name='{package}' versionCode='{version}' versionName='1.1'\n"
            f"native-code: '{abi}'\n")


def certificate(pin=verify.ORLA_CERT, count=1, signed="true"):
    return (f"Verified using v2 scheme (APK Signature Scheme v2): {signed}\n"
            f"Number of signers: {count}\nSigner #1 certificate SHA-256 digest: {pin}\n")


class PolicyTests(unittest.TestCase):
    def test_first_install_and_upgrade(self):
        for package, abis in verify.MINIMUM.items():
            for abi, version in abis.items():
                for installed in (0, version - 1):
                    self.assertEqual(verify.check_metadata(
                        metadata(package, version, abi), package, abi, installed), version)

    def test_reject_invalid_metadata(self):
        for case in (
            metadata(package=verify.CWS), metadata(abi="x86_64"),
            metadata(abi="arm64-v8a' 'x86_64"), metadata(version=1),
            metadata(version=0), metadata(version="1.1"), metadata(version=2**31),
            metadata() + "application-debuggable\n",
            metadata() + "versionCodeMajor='1'\n", metadata() * 2, "",
        ):
            with self.subTest(case=case), self.assertRaises(ValueError):
                verify.check_metadata(case, verify.GECKO, "arm64-v8a", 0)

    def test_reject_same_version_downgrade_and_unknown_state(self):
        for installed in (2, 3, -1):
            with self.subTest(installed=installed), self.assertRaises(ValueError):
                verify.check_metadata(metadata(), verify.GECKO, "arm64-v8a", installed)

    def test_cws_has_no_armv7_release(self):
        with self.assertRaises(ValueError):
            verify.check_metadata(metadata(verify.CWS, 815405875, "armeabi-v7a"),
                                  verify.CWS, "armeabi-v7a", 0)

    @patch.object(verify, "signer")
    def test_certificate_and_scheme_are_required(self, signer):
        signer.return_value = certificate()
        verify.verify_signature("file.apk", verify.ORLA_CERT)
        for report in (certificate("0" * 64), certificate(count=2),
                       certificate(signed="false"), certificate() * 2, ""):
            signer.return_value = report
            with self.subTest(report=report), self.assertRaises(ValueError):
                verify.verify_signature("file.apk", verify.ORLA_CERT)

    @patch.object(verify.subprocess, "check_output")
    def test_signature_failure_stops_before_metadata(self, run):
        run.side_effect = subprocess.CalledProcessError(1, "apksigner")
        with self.assertRaises(subprocess.CalledProcessError):
            verify.verify_release(__file__, verify.GECKO, "x86_64", 0)
        self.assertEqual(run.call_count, 1)


class LocalSigningTests(unittest.TestCase):
    """Optional offline checks using the 1.0 signed Gecko artifact and Android SDK."""
    apk = Path(__file__).resolve().parents[1] / "entrega/Orla-x86_64.apk"

    @unittest.skipUnless(apk.is_file(), "APK de referência indisponível")
    def test_old_release_and_modified_file(self):
        verify.verify_signature(self.apk, verify.ORLA_CERT)
        with self.assertRaisesRegex(ValueError, "Versão"):
            verify.verify_release(self.apk, verify.GECKO, "x86_64", 0)
        with tempfile.TemporaryDirectory() as folder:
            broken = Path(folder) / "truncated.apk"
            with self.apk.open("rb") as f:
                broken.write_bytes(f.read(4096))
            with self.assertRaises(subprocess.CalledProcessError):
                verify.verify_signature(broken, verify.ORLA_CERT)


if __name__ == "__main__":
    unittest.main()
