"""Run only with the disposable public profile + LocalModel fixture and PUBLIC_AI_DAILY_LIMIT=2."""
from concurrent.futures import ThreadPoolExecutor
import json
import secrets
import time
from urllib.request import Request, build_opener, ProxyHandler
from urllib.error import HTTPError
from uuid import uuid4

ROOT = "http://127.0.0.1:18469/api/"
local = build_opener(ProxyHandler({}))


def request(path, token=None, body=None, key=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    if key is not None:
        headers["Idempotency-Key"] = key
    req = Request(ROOT + path, None if body is None else json.dumps(body).encode(), headers)
    try:
        with local.open(req, timeout=15) as response:
            if path.startswith("ai/chat/stream/"):
                return response.status, response.read().decode()
            return response.status, json.load(response)["data"]
    except HTTPError as exc:
        payload = exc.read()
        try:
            return exc.code, json.loads(payload)
        except ValueError:
            return exc.code, {}


def call(path, token=None, body=None, expected=200, key=None):
    status, data = request(path, token, body, key)
    assert status == expected, (path, status, expected)
    return data


def credentials():
    return dict(username="fixture-" + secrets.token_hex(8), password=secrets.token_hex(16))


def quota(token):
    return call("ai/quota", token)


if __name__ == "__main__":
    call("ai/quota", expected=401)
    call("ai/parse", body={}, expected=401)
    call("ai/feedback", body={}, expected=401)
    call("auth/delete", body={}, expected=401)
    a, b = credentials(), credentials()
    first = call("auth/register", body=a)["token"]
    owner = call("auth/login", body=a)["token"]
    other = call("auth/register", body=b)["token"]
    q = quota(owner)
    assert q["limit"] == q["remaining"] == 2 and q["used"] == 0 and q["resetAt"] > time.time() * 1000
    call("mcp/tokens", owner, expected=403)
    call("ai/feedback", owner, {"message": " "}, 400)
    for _ in range(5):
        assert len(call("ai/feedback", owner, {"message": "local-only"})["ticket"]) == 36
    call("ai/feedback", owner, {"message": "limit"}, 429)
    call("ai/parse", owner, {}, 400)
    call("ai/parse", owner, {"rawText": "simulate-provider-error"}, 502)
    bad = call("ai/chat/task", owner, {"messages": [{"role": "user", "content": "simulate-provider-error"}]})
    assert '"status":"error"' in call("ai/chat/stream/" + bad, owner)
    for _ in range(30):
        if quota(owner)["remaining"] == 2:
            break
        time.sleep(0.1)
    assert quota(owner)["used"] == 0
    same = str(uuid4())
    parse = {"rawText": "lunch 18"}
    call("ai/parse", owner, parse, 400, "invalid")
    with ThreadPoolExecutor(4) as pool:
        results = list(pool.map(lambda _: request("ai/parse", owner, parse, same)[0], range(4)))
    assert sorted(results) == [200, 409, 409, 409], results
    assert quota(owner)["used"] == 1
    task = call("ai/chat/task", owner, {"messages": [{"role": "user", "content": "test"}]})
    assert "local-test-result" in call("ai/chat/stream/" + task, owner)
    assert "event: expired" in call("ai/chat/stream/" + task, other)
    assert "event: done" in call("ai/chat/stream/" + task + "?offset=4", owner)
    assert quota(owner)["remaining"] == 0
    assert call("ai/insight", owner, {}, 429)["errorCode"] == "AI_QUOTA"
    assert quota(other)["remaining"] == 2
    with ThreadPoolExecutor(4) as pool:
        results = list(pool.map(lambda _: request("ai/parse", other, parse, str(uuid4()))[0], range(4)))
    assert sorted(results) == [200, 200, 429, 429], results
    assert quota(other)["remaining"] == 0
    call("sync/push", owner, {"txs": []}, 403)
    call("sync/personal/v2", owner, {"items": []}, 403)
    call("sync/pull", owner, expected=403)
    call("ai/tool-audit", owner, expected=403)
    call("auth/delete", owner, {"password": secrets.token_hex(15)}, 403)
    assert quota(owner)["used"] == 2
    assert call("auth/delete", owner, {"password": a["password"]})["deleted"]
    call("ai/quota", owner, expected=401)
    revived = call("auth/register", body=a)["token"]
    call("ai/quota", first, expected=401)
    call("sync/pull", owner, expected=401)
    assert quota(revived)["used"] == 0
    call("sync/pull", revived, expected=403)
    assert "event: expired" in call("ai/chat/stream/" + task, revived)
    assert quota(other)["used"] == 2
    assert call("auth/delete", revived, {"password": a["password"]})["deleted"]
    assert call("auth/delete", other, {"password": b["password"]})["deleted"]
    print("PASS login, no sync or MCP, concurrent quota, deduplication, error refunds, stream resume, feedback, deletion and stale token rejection")
