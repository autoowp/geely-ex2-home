"""Makes offline map downloads work in a patched Google Maps Automotive 26.10.120003.E on the Geely EX2.

  python fix_offline.py IN.apk OUT.apk --ks my.keystore [--ks-pass pass:PASSWORD]

Google refuses offline map requests whose client info has an empty country. Ex2Hdr.smali fills it in from the
car's language setting (TH if it has none). Nothing else in the app changes. Bring your own APK: none is included.
Needs Python 3.8+, Java 11+, Android build-tools, and smali.jar + baksmali.jar in this folder (or SMALI_DIR).
"""
import argparse, glob, os, re, shutil, subprocess, sys, tempfile, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
B = r"Lorg/chromium/net/BidirectionalStream\$Builder;"
CALL = re.compile(r"invoke-virtual (\{\w+, \w+, \w+\}), " + B + r"->addHeader\(Ljava/lang/String;Ljava/lang/String;\)" + B
                  + r"(?!\s+(?:\.line \d+\s+)*move-result)")
FIXED = r"invoke-static \1, Lex2fix/Ex2Hdr;->a(Lorg/chromium/net/BidirectionalStream$Builder;Ljava/lang/String;Ljava/lang/String;)V"
TESTED, CALLS = "26.10.120003.E", 4


def patch(text):
    return CALL.subn(FIXED, text)


def run(*cmd):
    r = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, universal_newlines=True)
    if r.returncode:
        sys.exit("STOP: %s failed\n%s" % (os.path.basename(cmd[0]), r.stdout[-1500:]))


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("apk"); p.add_argument("out"); p.add_argument("--ks", required=True); p.add_argument("--ks-pass")
    a = p.parse_args()
    if os.path.exists(a.out):
        sys.exit("STOP: %s already exists" % a.out)
    exe = ".exe" if os.name == "nt" else ""
    java = os.path.join(os.environ["JAVA_HOME"], "bin", "java" + exe) if os.environ.get("JAVA_HOME") else "java"
    sdk = os.environ.get("ANDROID_HOME") or sys.exit("STOP: set ANDROID_HOME to the Android SDK folder")
    tools = sorted(glob.glob(os.path.join(sdk, "build-tools", "*")), key=lambda d: [int(n) for n in re.findall(r"\d+", os.path.basename(d))])
    jars = os.environ.get("SMALI_DIR", HERE)
    if not tools:
        sys.exit("STOP: no build-tools in " + sdk)

    badging = subprocess.run([os.path.join(tools[-1], "aapt2" + exe), "dump", "badging", a.apk], stdout=subprocess.PIPE).stdout
    if ("versionName='%s'" % TESTED).encode() not in badging:
        print("NOTE: only Maps %s was tested in a car; this APK is another version" % TESTED)

    with tempfile.TemporaryDirectory() as t, zipfile.ZipFile(a.apk) as z:
        for dex in sorted(n for n in z.namelist() if re.fullmatch(r"classes\d*\.dex", n)):
            data = z.read(dex)
            if b"Lex2fix/Ex2Hdr;" in data:
                sys.exit("STOP: this APK already has the fix")
            if b"Lorg/chromium/net/BidirectionalStream$Builder;" not in data or b"addHeader" not in data:
                continue
            src, tree = os.path.join(t, dex), os.path.join(t, dex + ".d")
            with open(src, "wb") as f:
                f.write(data)
            run(java, "-jar", os.path.join(jars, "baksmali.jar"), "d", "-a", "28", src, "-o", tree)
            hits = {}
            for f in glob.glob(os.path.join(tree, "**", "*.smali"), recursive=True):
                if os.path.join("org", "chromium") in f:
                    continue
                with open(f, encoding="utf-8", newline="") as h:
                    new, n = patch(h.read())
                if n:
                    hits[f] = new, n
            if hits:
                break
        else:
            sys.exit("STOP: the place to fix was not found; is this Google Maps Automotive?")
        found = sum(n for _, n in hits.values())
        if found != CALLS:
            sys.exit("STOP: expected %d calls, found %d; this is another Maps version" % (CALLS, found))
        for f, (new, _) in hits.items():
            with open(f, "w", encoding="utf-8", newline="") as h:
                h.write(new)
        os.mkdir(os.path.join(tree, "ex2fix"))
        shutil.copy(os.path.join(HERE, "Ex2Hdr.smali"), os.path.join(tree, "ex2fix"))
        run(java, "-jar", os.path.join(jars, "smali.jar"), "a", "-a", "23", tree, "-o", src)

        raw, aligned = os.path.join(t, "raw.apk"), os.path.join(t, "aligned.apk")
        with zipfile.ZipFile(raw, "w") as o:
            for i in z.infolist():
                if re.fullmatch(r"META-INF/([^/]+\.(SF|RSA|DSA|EC)|MANIFEST\.MF)", i.filename):
                    continue
                if i.filename == dex:
                    o.write(src, dex, compress_type=i.compress_type)
                else:
                    o.writestr(i, z.read(i), compress_type=i.compress_type)
        run(os.path.join(tools[-1], "zipalign" + exe), "-p", "4", raw, aligned)
        sign = [java, "-jar", os.path.join(tools[-1], "lib", "apksigner.jar")]
        subprocess.run(sign + ["sign", "--ks", a.ks] + (["--ks-pass", a.ks_pass] if a.ks_pass else []) + ["--out", a.out, aligned], check=True)
        run(*sign, "verify", a.out)
    print("fixed %s (%d calls) -> %s" % (dex, found, a.out))


if __name__ == "__main__":
    one = "invoke-virtual {v0, p1, v1}, Lorg/chromium/net/BidirectionalStream$Builder;->addHeader(Ljava/lang/String;Ljava/lang/String;)Lorg/chromium/net/BidirectionalStream$Builder;"
    assert patch(one + "\n\n    .line 96\n    return-void")[1] == 1
    assert patch(one + "\n\n    .line 96\n    move-result-object v0")[1] == 0  # its result is used: a void call would break it
    main()
