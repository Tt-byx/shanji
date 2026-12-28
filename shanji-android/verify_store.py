"""Inspect a real store APK with Android SDK Build Tools, without installing it."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import ssl
import subprocess
from urllib.parse import urlsplit
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
SDK = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT") or Path.home() / "development/android-sdk"


def check(condition, message):
    if not condition:
        raise SystemExit("未通过 · " + message)


def verify_manifest(aapt, apk, preview):
    tree = subprocess.check_output([aapt, "dump", "xmltree", apk, "AndroidManifest.xml"],
                                   encoding="utf-8", errors="replace")
    expected = "com.shanji.app.local" + (".preview" if preview else "")
    check(f' A: package="{expected}"' in tree, "包名与所选版本不符")
    check(" E: queries " not in tree and "android:networkSecurityConfig" not in tree,
          "检测到应用查询或自定义网络策略")
    for flag in ("allowBackup", "usesCleartextTraffic", "fullBackupContent"):
        check(re.search(rf"android:{flag}\(\w+\)=\(type 0x12\)0x0\b", tree), f"{flag} 未关闭")
    debug = re.search(r"android:debuggable\(\w+\)=\(type 0x12\)(0x\w+)", tree)
    check(bool(debug and int(debug[1], 16)) == preview, "调试状态与版本不符")
    if not preview:
        check("android:testOnly" not in tree, "正式包被标记为 testOnly")

    permissions = set()
    exported = []
    for node in re.split(r"(?m)^\s*E: ", tree)[1:]:
        tag = node.split()[0]
        attr = re.search(r'android:name\(\w+\)="([^"]+)"', node)
        name = attr[1] if attr else ""
        if tag.startswith("uses-permission"):
            permissions.add(name)
        if tag in ("activity", "activity-alias", "provider", "service", "receiver"):
            flag = re.search(r"android:exported\(\w+\)=\(type 0x12\)(0x\w+)", node)
            check(flag, f"未显式设置组件导出状态 {name}")
            if int(flag[1], 16):
                exported.append(name)
    check(exported == ["com.shanji.app.MainActivity"], f"导出入口异常 {exported}")
    for component in ("ShareCaptureActivity", "PaymentNotifyListener", "CaptureActionReceiver",
                      "SkillAlarmReceiver", "BIND_NOTIFICATION_LISTENER_SERVICE"):
        check(component not in tree, f"仍含未开放的组件 {component}")
    allowed = {"android.permission.POST_NOTIFICATIONS", "android.permission.RECEIVE_BOOT_COMPLETED",
               "android.permission.USE_BIOMETRIC",
               f"{expected}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
    check(permissions == allowed, f"权限清单有变化，请逐项确认 {sorted(permissions ^ allowed)}")
    print(f"清单通过 · {expected} · {len(permissions)} 项权限 · 仅导出主入口")


def verify_resources(apk):
    # 只查找本机已配置的个人服务地址与公开 CA，不输出这些值。
    needles = [b"shanji_ca.der", b"server-url.properties", b"server-ca.pem", b"store.properties"]
    backend = ROOT / "server-url.properties"
    if backend.is_file():
        match = re.search(r"(?m)^\s*serverUrl\s*=\s*(\S+)", backend.read_text(encoding="utf-8-sig"))
        host = urlsplit(match[1]).hostname if match else None
        if host and host != "example.invalid":
            needles.extend(host.encode(enc) for enc in ("utf-8", "utf-16le"))
    ca = ROOT / "server-ca.pem"
    if ca.is_file():
        needles.append(ssl.PEM_cert_to_DER_cert(ca.read_text(encoding="ascii").strip()))
    with ZipFile(apk) as archive:
        for entry in archive.infolist():
            data = archive.read(entry)
            check(not any(key in entry.filename.encode() or key in data for key in needles),
                  "检测到个人配置或私有信任材料")
    print("资源检查通过 · 已检查本机可用的个人配置")


def verify_signing(signer, args):
    result = subprocess.run(["java", "-jar", signer, "verify", "--verbose", "--print-certs", args.apk],
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf-8", errors="replace")
    if args.mode == "unsigned":
        check(result.returncode and "Missing META-INF/MANIFEST.MF" in result.stdout,
              "预期未签名 APK，请核对文件和 apksigner 环境")
        print("未签名 · 仅供静态检查，无法安装或提交")
        return
    check(result.returncode == 0 and "Number of signers: 1" in result.stdout and
          re.search(r"Verified using v[23] scheme .+: true", result.stdout), "APK 签名验证失败")
    if args.mode == "preview":
        print("预览签名有效 · 仅用于测试")
        return
    check("android debug" not in result.stdout.lower(), "检测到调试证书")
    digest = re.search(r"Signer #1 certificate SHA-256 digest: ([0-9a-f]+)", result.stdout)
    check(digest and digest[1] == args.signer_sha256.replace(":", "").lower(), "签名证书指纹不匹配")
    print("正式包签名通过 · 与指定证书一致")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--sdk", type=Path, default=SDK)
    parser.add_argument("--mode", choices=("release", "unsigned", "preview"), default="release")
    parser.add_argument("--signer-sha256", default="", help="Expected release certificate SHA-256")
    args = parser.parse_args()
    if args.mode == "release" and not args.signer_sha256:
        parser.error("正式包检查需要 --signer-sha256，请从独立保管的证书记录取得指纹")
    tools = args.sdk / "build-tools/36.0.0"
    aapt = tools / ("aapt.exe" if os.name == "nt" else "aapt")
    signer = tools / "lib/apksigner.jar"
    check(aapt.is_file() and signer.is_file(), "请用 --sdk 指定安装 Build Tools 36.0.0 的 Android SDK")
    check(args.apk.is_file(), "APK 文件不存在")
    verify_manifest(aapt, args.apk, args.mode == "preview")
    verify_resources(args.apk)
    verify_signing(signer, args)
    print("APK SHA-256 · " + hashlib.sha256(args.apk.read_bytes()).hexdigest())
