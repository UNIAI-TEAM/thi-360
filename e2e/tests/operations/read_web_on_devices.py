"""Run real Android and iOS readers on a receipt made by Chromium in the still-live test project."""
import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shlex
import shutil
import subprocess
import xml.etree.ElementTree as ET
from ios_receipt import API, WEB, receipt_environment, run_reader

PREFIX="vn.unicom.thi360.feature.support."
RUNNER="vn.unicom.thi360.test/androidx.test.runner.AndroidJUnitRunner"
ACTIVITY_TEST="WebReceiptInteropInstrumentedTest"
ORIGIN="http://10.0.2.2:8080"

def require(condition,message):
    if not condition:raise ValueError(message)

def producer_case(path):
    cases=ET.parse(path).findall(".//testcase")
    require(len(cases)==1 and cases[0].get("name")=="create a web receipt and two readable files for the native readers" and
            "web-native-receipt.spec.ts" in cases[0].get("classname","") and
            all(cases[0].find(status) is None for status in ("skipped","failure","error")),"Expected one successful web writer")
    return cases[0].get("name")

def instrument_summary(text,cls,method):
    require(not re.search(r"FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed",text) and
            re.search(r"(?m)^OK \(1 tests?\)\s*$",text) is not None and
            re.search(r"(?m)^INSTRUMENTATION_CODE: -1\s*$",text) is not None,"Android reader did not pass")
    require(re.search(r"(?m)^INSTRUMENTATION_STATUS: class="+re.escape(PREFIX+cls)+r"\s*$",text) is not None and
            re.search(r"(?m)^INSTRUMENTATION_STATUS: test="+re.escape(method)+r"\s*$",text) is not None,"Unexpected Android test")
    return {k:v for k,v in re.findall(r"(?m)^INSTRUMENTATION_STATUS: (sessionFingerprint)=([0-9a-f]{64})\s*$",text)}

def read_android(args,r):
    require(re.fullmatch(r"emulator-\d+",args.serial) is not None,"Use the disposable Android emulator")
    adb=[args.adb,"-s",args.serial]
    def shell(*cmd):
        return subprocess.check_output([*adb,"shell",*cmd],timeout=15).decode().strip()
    require(shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="34","Expected a test API 34 emulator")
    for name,expected in (("vn.unicom.thi360",args.apk_sha256),("vn.unicom.thi360.test",args.test_apk_sha256)):
        require(re.fullmatch(r"[0-9a-f]{64}",expected) is not None,"Expected an APK SHA-256 from the current build")
        path=shell("pm","path",name)
        require(re.fullmatch(r"package:/data/app/[^\s]+/base\.apk",path) is not None,"Expected one installed test APK")
        digest=hashlib.sha256()
        with subprocess.Popen([*adb,"exec-out","cat",path[8:]],stdin=subprocess.DEVNULL,stdout=subprocess.PIPE) as proc:
            for chunk in iter(lambda:proc.stdout.read(1024*1024),b""):digest.update(chunk)
            require(proc.wait(timeout=30)==0 and digest.hexdigest()==expected,"Installed APK differs from this run's build")
    def test(cls,method,params):
        argv=["am","instrument","-w","-r","-e","class",PREFIX+cls+"#"+method]
        for k,v in params.items():argv+=["-e",k,v]
        # Pass the ephemeral password on stdin. Never put it in host process arguments, output packets or logs.
        raw=subprocess.run([*adb,"shell","sh"],input=(shlex.join([*argv,RUNNER])+"\n").encode(),
                           capture_output=True,timeout=180,check=True)
        return instrument_summary(raw.stdout.decode(errors="replace"),cls,method)
    sessions=[]
    for who,test_name,owner in (("A","readWebReceipt","ownerId"),("B","secondOwnerCannotReadWebReceipt","secondOwnerId")):
        user=os.environ["HT_"+who+"_USER"];password=os.environ["HT_"+who+"_PASSWORD"]
        require(re.fullmatch("support-"+who.lower()+r"\.[a-f0-9]{12}",user) and password and "\n" not in password and "\r" not in password,
                "Expected independent disposable learner credentials")
        login=test("DeviceEnrollmentInstrumentedTest","signInToLeasedRealm",{"fixtureUser":user,"fixturePassword":password,
            "expectedOwner":r[owner],"apiBaseUrl":ORIGIN})
        sessions.append(login["sessionFingerprint"])
        test(ACTIVITY_TEST,test_name,{"apiBaseUrl":ORIGIN,**{k:r[k] for k in
            ("runId","receiptId","ticketId","messageKey","messageId","file1Id","file2Id","ownerId","secondOwnerId")}})
    require(len(set(sessions))==2,"Expected independent Android sessions")

def fresh_web_receipt(tree,output,env,register):
    # This controller owns the writer output; it never accepts an old receipt/JUnit pair.
    output.mkdir(exist_ok=False)
    conf=output/"writer.cjs"; junit=output/"web.xml"; results=output/"writer-results"
    config={"testDir":str(tree/"e2e/tests/operations"),"workers":1,"retries":0,"timeout":180000,
            "outputDir":str(results),"reporter":[["list"],["junit",{"outputFile":str(junit)}]],
            "use":{"browserName":"chromium","trace":"off","screenshot":"off","video":"off"}}
    conf.write_text("module.exports="+json.dumps(config),encoding="utf8")
    writer_env={**env,"THI360_WEB_URL":WEB,"THI360_API_URL":API,"THI360_ADMIN_URL":"http://127.0.0.1:23105",
                "HT_REGISTER_ACCOUNTS":"1" if register else "0"}
    subprocess.run([shutil.which("node") or "node",str(tree/"e2e/node_modules/@playwright/test/cli.js"),
                    "test","-c",str(conf),"web-native-receipt.spec.ts"],env=writer_env,cwd=tree/"e2e",timeout=240,check=True)
    label=producer_case(junit)
    receipts=list(results.rglob("web-receipt.json"));require(len(receipts)==1,"Expected a single fresh browser receipt")
    receipt=receipts[0];row=json.loads(receipt.read_bytes());receipt_environment(row,row["runId"])
    return receipt,row,junit,label

def main():
    p=argparse.ArgumentParser(description=__doc__)
    for key in ("web-output","derived","result","packet"):p.add_argument("--"+key,type=Path,required=True)
    for key in ("serial","simulator","apk-sha256","test-apk-sha256"):p.add_argument("--"+key,required=True)
    p.add_argument("--adb",default="adb");p.add_argument("--register-accounts",action="store_true")
    args=p.parse_args()
    require(platform.system()=="Darwin","Use the Mac with the enrolled simulator and dedicated ADB emulator")
    require(not args.packet.exists() and not args.result.exists(),"Choose fresh result paths")
    require(os.environ.get("COMPOSE_PROJECT_NAME")=="uni3030-web-positive-r1","Expected the private fixture project")
    for who in ("A","B"):
        require(re.fullmatch("support-"+who.lower()+r"\.[a-f0-9]{12}",os.environ.get("HT_"+who+"_USER","")) and
                os.environ.get("HT_"+who+"_PASSWORD"),"Expected both private fixture credentials")
    tree=Path(__file__).resolve().parents[3]
    args.receipt,r,junit,web=fresh_web_receipt(tree,args.web_output.resolve(),os.environ,args.register_accounts)
    args.run_id=r["runId"]
    # The controller must keep the same private DB, bucket, issuer and test accounts live through both readers.
    read_android(args,r);run_reader(args)
    packet={"runId":r["runId"],"ticketId":r["ticketId"],"receiptId":r["receiptId"],"messageId":r["messageId"],
            "fileIds":[r["file1Id"],r["file2Id"]],"webTest":web,"webJUnitSHA256":hashlib.sha256(junit.read_bytes()).hexdigest(),
            "androidReaderCases":["readWebReceipt","secondOwnerCannotReadWebReceipt"],"androidSerial":args.serial,
            "apkSha256":args.apk_sha256,"testApkSha256":args.test_apk_sha256,
            "iOSReaderCase":"SupportFlowUITests/testReadsWebReceipt","iOSSimulator":args.simulator,
            "xcresult":str(args.result.resolve()),"completedAt":dt.datetime.now(dt.timezone.utc).isoformat()}
    with args.packet.open("x",encoding="utf8") as out:json.dump(packet,out,indent=2);out.write("\n")

if __name__=="__main__":main()
