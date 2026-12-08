"""Prepare a private native test build or read this run's web receipt with the actual iOS app."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import plistlib
import re
import ssl
import subprocess
import uuid

API = "http://127.0.0.1:23106"
ISSUER = "https://127.0.0.1:23842/presentation"
WEB = "http://127.0.0.1:23104"
IDS = {"ownerId":"HT_OWNER_ID", "secondOwnerId":"HT_SECOND_OWNER_ID", "runId":"HT_RUN_ID", "receiptId":"HT_RECEIPT_ID", "ticketId":"HT_TICKET_ID",
       "messageKey":"HT_MESSAGE_KEY", "messageId":"HT_MESSAGE_ID", "file1Id":"HT_FILE1_ID", "file2Id":"HT_FILE2_ID"}
TEST = "SupportFlowUITests/testReadsWebReceipt"

def receipt_environment(receipt, run_id):
    def checked(value):
        parsed = uuid.UUID(value)
        if not parsed.int or str(parsed) != value:
            raise ValueError("Expected a canonical nonzero fixture UUID")
        return value
    ids = {dst:checked(receipt[src]) for src,dst in IDS.items()}
    if ids["HT_RUN_ID"] != checked(run_id):
        raise ValueError("This receipt belongs to another run")
    if ids["HT_FILE1_ID"] == ids["HT_FILE2_ID"] or checked(receipt["ownerId"]) == checked(receipt["secondOwnerId"]):
        raise ValueError("Expected two files and two independent learners")
    return {"TEST_RUNNER_"+key:value for key,value in ids.items()}

def make_plist(public_cert, output):
    # The fixture uses the public certificate read from the IOS holder itself, never a private key.
    cert = public_cert.read_bytes()
    if not cert or len(cert)>16384 or b"PRIVATE KEY" in cert or output.name!="NativeEnrollment.plist":
        raise ValueError("Expected one public IOS certificate and a NativeEnrollment.plist output")
    if cert.startswith(b"-----BEGIN CERTIFICATE-----"):
        if cert.count(b"-----BEGIN CERTIFICATE-----")!=1:
            raise ValueError("Expected exactly one certificate")
        cert=ssl.PEM_cert_to_DER_cert(cert.decode("ascii"))
    # Parse the certificate rather than accidentally pinning a CSR, SPKI, or PKCS#12 container.
    decoded=subprocess.run(["openssl","x509","-inform","DER","-outform","DER"],input=cert,capture_output=True,check=True)
    if not cert or decoded.stdout!=cert:
        raise ValueError("Unexpected data in certificate")
    data={"apiOrigin":API,"issuer":ISSUER,"certificateSHA256":hashlib.sha256(cert).hexdigest()}
    with output.open("xb") as f: plistlib.dump(data,f)

def assert_single_reader(tests):
    cases=[]
    def walk(node):
        if node.get("nodeType")=="Test Case":cases.append(node)
        for child in node.get("children",[]):walk(child)
    for root in tests["testNodes"]:walk(root)
    if len(cases)!=1 or cases[0].get("result")!="Passed" or cases[0].get("nodeIdentifier","").removesuffix("()")!=TEST:
        raise ValueError("Expected one passed native reader case; skipped/absent/other cases do not qualify")

def run_reader(args):
    fields=receipt_environment(json.loads(args.receipt.read_bytes()),args.run_id)
    if platform.system()!="Darwin":
        raise RuntimeError("The iOS reader requires Xcode on macOS")
    simulator = str(uuid.UUID(args.simulator)).upper()  # Xcode matches CoreSimulator destination IDs case-sensitively.
    output=args.result.resolve()
    if output.suffix!=".xcresult" or output.exists():
        raise ValueError("Choose a new xcresult path for this run")
    pwd=Path(__file__).resolve().parents[3]/"apps/ios"
    env=os.environ.copy()
    for who in ("A","B"):
        name=env["HT_"+who+"_USER"]
        if not re.fullmatch("support-"+who.lower()+r"\.[a-f0-9]{12}",name) or not env["HT_"+who+"_PASSWORD"]:
            raise ValueError("Expected the two private run accounts")
        for attr in ("USER","PASSWORD"):
            k="HT_"+who+"_"+attr
            fields["TEST_RUNNER_"+k]=env[k]
    env.update(fields,TEST_RUNNER_THI360_SMOKE_API_URL=API,TEST_RUNNER_HT_WEB_URL=WEB)
    subprocess.run(["xcodebuild","-project","Thi360.xcodeproj","-scheme","Thi360Dev",
                    "-destination","platform=iOS Simulator,id="+simulator,"-derivedDataPath",str(args.derived.resolve()),
                    "-parallel-testing-enabled","NO","-onlyUsePackageVersionsFromResolvedFile","-skipPackageUpdates",
                    "-skipPackagePluginValidation","-collect-test-diagnostics","never","-resultBundlePath",str(output),"test","-only-testing:Thi360UITests/"+TEST],env=env,cwd=pwd,check=True)
    completed=subprocess.check_output(["xcrun","xcresulttool","get","test-results","tests","--path",str(output)])
    assert_single_reader(json.loads(completed))

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest="command",required=True)
    s=sub.add_parser("plist");s.add_argument("public_cert",type=Path);s.add_argument("output",type=Path)
    s=sub.add_parser("read")
    for k in ("receipt","derived","result"):s.add_argument("--"+k,type=Path,required=True)
    for k in ("run-id","simulator"):s.add_argument("--"+k,required=True)
    args=p.parse_args()
    if args.command=="plist":make_plist(args.public_cert,args.output)
    else:run_reader(args)
