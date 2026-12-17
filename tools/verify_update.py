"""Verify a signed Orla APK before installing it. Python 3.11+ and Android Build Tools."""

import argparse
import hashlib
import os
import re
import subprocess
from pathlib import Path


ORLA_CERT = "10bde9d6f297ff6348902df9684f549ecf869a5d44537fceb5b9c789f753eab2"
GECKO = "br.com.orla.browser"
CWS = "br.com.orla.chromiumapp"
# Minimum versionCode per package and ABI. Never compare a marketing versionName.
MINIMUM = {
    GECKO: {"arm64-v8a": 2, "armeabi-v7a": 2, "x86_64": 2},
    CWS: {"arm64-v8a": 815405875, "x86_64": 812704280},
}


def sdk_root():
    configured = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    if configured:
        return Path(configured)
    return Path(os.getenv("LOCALAPPDATA", Path.home())) / "Android" / "Sdk"


def build_tools():
    return sdk_root() / "build-tools" / "36.0.0"


def signer(*args):
    # Invoke the SDK JAR directly, without a .bat wrapper interpreting user paths.
    java = "java.exe" if os.name == "nt" else "java"
    if os.getenv("JAVA_HOME"):
        java = Path(os.environ["JAVA_HOME"]) / "bin" / java
    elif os.name == "nt":
        jbr = Path(os.environ["ProgramFiles"]) / "Android/Android Studio/jbr/bin/java.exe"
        if jbr.is_file():
            java = jbr
    return subprocess.check_output(
        [java, "-Duser.language=en", "-Duser.country=US", "-jar",
         build_tools() / "lib/apksigner.jar", *args], encoding="utf-8", errors="replace",
        timeout=240,
    )


def verify_signature(apk, certificate):
    report = signer("verify", "--verbose", "--print-certs", apk)
    pins = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})$", report, re.M)
    if pins != [certificate] or not re.search(r"^Number of signers: 1$", report, re.M):
        raise ValueError("Certificado inesperado ou múltiplos signatários.")
    if not re.search(r"^Verified using v(?:2|3|3\.1) scheme [^\n]+: true$", report, re.M):
        raise ValueError("Assinatura APK v2 ou superior obrigatória.")


def check_metadata(report, package, abi, installed):
    minimum = MINIMUM.get(package, {}).get(abi)
    if minimum is None or installed < 0:
        raise ValueError("Pacote, arquitetura ou versão instalada inválidos.")
    identities = re.findall(r"^package: name='([^']+)' versionCode='([0-9]+)'", report, re.M)
    if len(identities) != 1 or identities[0][0] != package or "versionCodeMajor=" in report:
        raise ValueError("Identidade ou formato de versão inesperado.")
    if re.findall(r"^native-code: (.+)$", report, re.M) != [f"'{abi}'"]:
        raise ValueError("O APK não corresponde à arquitetura esperada.")
    if re.search(r"^application-debuggable\b", report, re.M):
        raise ValueError("Build de depuração recusada.")
    version = int(identities[0][1])
    if not minimum <= version <= 2147483647 or version <= installed:
        raise ValueError(f"Versão {version} recusada. Instalada {installed}, mínima {minimum}.")
    return version


def verify_release(apk, package, abi, installed):
    apk = Path(apk).resolve(strict=True)
    verify_signature(apk, ORLA_CERT)
    aapt = "aapt2.exe" if os.name == "nt" else "aapt2"
    report = subprocess.check_output(
        [build_tools() / aapt, "dump", "badging", apk], timeout=90,
        encoding="utf-8", errors="replace",
    )
    return check_metadata(report, package, abi, installed)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--package", required=True, choices=MINIMUM)
    parser.add_argument("--abi", required=True)
    parser.add_argument("--installed-version", type=int, required=True,
                        help="versionCode instalado, ou 0 para instalação nova")
    args = parser.parse_args()
    try:
        version = verify_release(args.apk, args.package, args.abi, args.installed_version)
        with args.apk.open("rb") as src:
            digest = hashlib.file_digest(src, "sha256").hexdigest()
        print(f"{args.package} {args.abi} versionCode={version} SHA-256={digest}")
    except (OSError, subprocess.SubprocessError, ValueError) as error:
        parser.exit(1, f"APK recusado. {error}\n")


if __name__ == "__main__":
    main()
