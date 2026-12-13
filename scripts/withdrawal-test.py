#!/usr/bin/env python3
"""Run only against a disposable local Supabase with the combined FE/BE migrations."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import re
import urllib.error
import urllib.request
import uuid
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("--status-file", type=Path, required=True)
parser.add_argument("--api", required=True)
args = parser.parse_args()
config = dict(line.split("=", 1) for line in args.status_file.read_text().splitlines()
              if re.match(r"^[A-Z_]+=", line))
sb = config["API_URL"].strip('"')
for base in (args.api, sb):
    if not re.fullmatch(r"http://(localhost|127\.0\.0\.1):\d+", base):
        raise SystemExit("Only local services are allowed")
public = config["PUBLISHABLE_KEY"].strip('"')
admin = config["SECRET_KEY"].strip('"')


def call(path, token=None, method="GET", data=None, status=(200,), privileged=False):
    backend = path.startswith("/api/")
    headers = {}
    if not backend:
        headers["apikey"] = admin if privileged else public
    if token:
        headers["Authorization"] = "Bearer " + token
    if isinstance(data, bytes):
        headers["Content-Type"] = "image/jpeg" if path.endswith(".jpg") else "application/pdf"
    elif data is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(data).encode()
    req = urllib.request.Request((args.api if backend else sb) + path, data, headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=90) as response:
            code, raw = response.status, response.read()
    except urllib.error.HTTPError as error:
        code, raw = error.code, error.read()
    assert code in status, (method, path.split("?")[0], code, raw[:200])
    if raw and code < 300:
        return json.loads(raw)


def uid():
    return str(uuid.uuid4())


def signup(email):
    credentials = dict(email=email, password=uid() + "Aa1!")
    call("/auth/v1/admin/users", method="POST", data=dict(credentials, email_confirm=True),
         status=(200, 201), privileged=True)
    result = call("/auth/v1/token?grant_type=password", method="POST", data=credentials)
    return result["user"]["id"], result["access_token"]


def insert(table, row, status=(201,)):
    call("/rest/v1/" + table, method="POST", data=row, privileged=True, status=status)


def check_rows(table, field, value, expected):
    assert len(call(f"/rest/v1/{table}?{field}=eq.{value}", privileged=True)) == expected, table


def upload(user, token, key, status=(200, 201)):
    call(f"/storage/v1/object/course-materials/{user}/{key}/source.pdf",
         token, "POST", b"%PDF-1.4", status)


email = uid() + "@example.test"
owner, token = signup(email)
other, second = signup(uid() + "@example.test")
call("/api/me", token)
call("/api/me", token, "DELETE", {"id": other}, (400,))
call("/api/me", method="DELETE", status=(401,))
call("/api/me/onboarding", token, "PUT", {"finishReason": "completed"})
upload(other, second, "retained")
insert("session_folders", dict(owner_id=other, name="retained"))
for number in range(2):
    folder = call("/api/instructor/folders", token, "POST",
                  dict(name="Test " + str(number), colorIndex=1, purpose="other", purposeLabel="test"))
    key = uid()
    upload(owner, token, key)
    draft = dict(id=uid(), courseId=uid(), materialId=uid(), materialVersionId=uid(),
                 folderId=folder["id"], title="Test", fileName="fixture.pdf",
                 sourcePath=owner + "/" + key + "/source.pdf", code=uuid.uuid4().hex[:8].upper(),
                 status="before", currentSlide=0, presentationInteractions=True, showQuestionPins=True,
                 showPresentationQr=True, presentationQrPosition="top-right",
                 questionCategories={"concept": {"label": "Concept", "enabled": True, "archived": False}},
                 slides=[dict(id=uid(), pageIndex=0, sourcePageIndex=0)])
    call("/api/instructor/materials", token, "POST", draft)
    call("/rest/v1/session_folders?id=eq." + folder["id"], method="PATCH",
         data={"shown_lecture_id": draft["id"]}, privileged=True, status=(204,))
    insert("ai_insight_reports", dict(owner_id=owner, material_id=draft["materialId"]))
    question = uid()
    insert("questions", dict(id=question, course_id=draft["courseId"], lecture_id=draft["id"],
                             author_id=other, raw_text="example"))
    insert("answers", dict(question_id=question, author_id=owner, body="example"))
# A full RPC page plus a second bucket, including never-registered uploads.
with ThreadPoolExecutor(max_workers=5) as pool:
    list(pool.map(lambda i: upload(owner, token, f"orphan-{i}"), range(101)))
call("/storage/v1/object/lecture-slides/" + owner + "/render/slide.jpg", token,
     "POST", b"\xff\xd8\xff\xd9", (200, 201))
insert("storage_cleanup_jobs", dict(owner_id=owner, bucket="lecture-slides",
       object_path=owner + "/render/slide.jpg"))
rpc = "/rest/v1/rpc/ohpin_withdrawal"
claim = dict(target=owner, lease=uid(), action="claim")
call(rpc, second, "POST", claim, (401, 403, 404))
with ThreadPoolExecutor(max_workers=2) as pool:
    attempts = [claim, dict(claim, lease=uid())]
    states = list(pool.map(lambda row: call(rpc, method="POST", data=row, privileged=True)["status"],
                           attempts))
assert sorted(states) == ["busy", "claimed"]
claim = attempts[states.index("claimed")]
call("/api/me", token, status=(409,))
call("/api/me", token, "DELETE", status=(409,))
upload(owner, token, "late", (400, 403))
insert("instructor_reports", dict(owner_id=owner, material_id=draft["materialId"],
       lecture_id=draft["id"], title="late", file_name="late"), (403,))
call(rpc, method="POST", data=dict(claim, action="release"), privileged=True)
call("/api/me", token, "DELETE", status=(204,))
call("/api/me", token, status=(401,))
call("/api/me", token, "DELETE", status=(401,))
upload(owner, token, "expired", (400, 403))
for table in ["session_folders", "courses", "ai_insight_reports", "storage_cleanup_jobs"]:
    check_rows(table, "owner_id", owner, 0)
check_rows("user_onboarding", "user_id", owner, 0)
check_rows("questions", "id", question, 0)
check_rows("answers", "question_id", question, 0)
check_rows("session_folders", "owner_id", other, 1)
assert call("/storage/v1/object/list/course-materials", second, "POST",
            {"prefix": other + "/retained"})[0]["name"] == "source.pdf"
new_id, new_token = signup(email)
assert new_id != owner
check_rows("courses", "owner_id", new_id, 0)
call("/api/me", new_token, "DELETE", status=(204,))
call("/api/me", second, "DELETE", status=(204,))
print("Local account withdrawal checks passed")
