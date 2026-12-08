"""Verify one local WEB -> Android receipt from an archived test run. Does not start Docker."""
import hashlib
import json
import re
import sys
from pathlib import Path
from xml.etree import ElementTree


def require(condition, why):
    if not condition:
        raise ValueError(why)


def verify(run):
    result = json.loads((run / "result.json").read_bytes())
    receipt, = (run / "web-results").rglob("web-receipt.json")
    ids = json.loads(receipt.read_bytes())
    joined = result.get("webToAndroid", {})
    require(result.get("released") is True, "Temporary stack was not released")
    require(joined.get("androidRead") is True and joined.get("secondOwnerDenied") is True,
            "Missing successful Android owner/second-owner checks")
    keys = ("runId", "ownerId", "secondOwnerId", "ticketId", "receiptId", "messageId", "messageKey", "file1Id", "file2Id")
    require(all(ids[k] == joined.get(k) for k in keys), "Web and native IDs differ")
    require(ids["ownerId"] != ids["secondOwnerId"] and ids["file1Id"] != ids["file2Id"], "Reused owner or file")
    web = ElementTree.parse(run / "web.xml").findall(".//testcase")
    require(len(web) == 1 and not any(web[0].find(t) is not None for t in ("failure","error","skipped")),
            "Web writer did not pass once")
    proofs = [receipt, run / "web.xml"]
    for method in ("readWebReceipt", "secondOwnerCannotReadWebReceipt"):
        log, = run.glob(method + "-*.log")
        data = log.read_text(encoding="utf8")
        require(method in data and "WebReceiptInteropInstrumentedTest" in data and
                "OK (1 test)" in data and "FAILURES!!!" not in data, "Failed native check: " + method)
        proofs.append(log)
    observed = set()
    for line in (run / "api-local.log").read_text(encoding="utf8", errors="replace").splitlines():
        match = re.search(r'user=([\w-]+)\].*?method="(\w+)" path="([^"]+)" status="(\d+)"', line)
        if match:
            observed.add(match.groups())
    root = "/api/v1/me/support"
    for owner, status in ((ids["ownerId"], "200"), (ids["secondOwnerId"], "404")):
        detail = root + "/tickets/" + ids["ticketId"]
        for path in (detail, detail+"/messages", detail+"/receipts/"+ids["messageKey"]):
            require((owner, "GET", path, status) in observed, "Missing server-side check for "+path)
        for key in ("file1Id", "file2Id"):
            path = root + "/files/" + ids[key] + "/content"
            require((owner, "HEAD", path, status) in observed, "Missing native file check for "+key)
            if status == "200":
                require((owner, "GET", path, status) in observed, "Missing file download for "+key)
    return {"ids": ids, "android": "passed", "ios": "not verified by this run", "apk": result["apk"],
            "evidenceSha256": {str(p.relative_to(run)): hashlib.sha256(p.read_bytes()).hexdigest() for p in proofs}}


if __name__ == "__main__":
    print(json.dumps(verify(Path(sys.argv[1])), indent=2))
