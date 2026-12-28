"""Smoke test against the disposable local Spring Boot/MySQL stack only."""
from concurrent.futures import ThreadPoolExecutor
import json
import secrets
from urllib.request import Request, urlopen
from urllib.error import HTTPError

BASE = 'http://127.0.0.1:18467/api/'


def call(path, body=None, token=None, expected=200):
    req = Request(BASE + path, None if body is None else json.dumps(body).encode(),
                  {'Content-Type': 'application/json'})
    if token:
        req.add_header('Authorization', 'Bearer ' + token)
    try:
        with urlopen(req, timeout=10) as response:
            result = json.load(response)
            assert response.status == expected and result['code'] == 0
            return result['data']
    except HTTPError as e:
        if e.code != expected:
            raise


def register():
    return call('auth/register', {'username': 'test' + secrets.token_hex(8),
                'password': secrets.token_hex(16)})['token']


def exchange(token, *rows):
    return call('sync/personal', {'items': rows}, token)['items']


def item(kind, key, data, stamp=100):
    return dict(kind=kind, key=key, payload=json.dumps(data, ensure_ascii=False),
                deleted=0, updatedAt=stamp)


if __name__ == '__main__':
    a, b = register(), register()
    call('sync/push', dict(txs=[], accounts=[], budgets=[], fixeds=[]), a)
    assert not call('sync/pull?since=0', token=a)['txs']
    rows = [item('watch', 'w', dict(keyword='午饭', category='dining')),
            item('rating', 't', -1), item('asset', 't', dict(name='耳机')),
            item('wish', 'id', dict(id='id', name='键盘', price=299, days=7, since='2026-12-22'))]
    assert len(exchange(a, *rows)) == 4 and not exchange(b)
    assert len(exchange(b, rows[1])) == 1
    deleted = dict(rows[1], deleted=1, payload='', updatedAt=101)
    exchange(a, deleted)
    assert exchange(a, *rows)[0] == deleted
    assert exchange(a, dict(rows[1], updatedAt=101))[0] == deleted
    assert exchange(b) == [rows[1]]
    bad = item('rating', 'bad', 9)
    for batch in [[item('rating', 'rollback', 0), bad], [rows[0]] * 501, [bad], [rows[1], rows[1]]]:
        call('sync/personal', {'items': batch}, a, 400)
    assert len(exchange(a)) == 4
    with ThreadPoolExecutor(4) as pool:
        list(pool.map(lambda n: exchange(a, item('rating', 't', 1, n)), range(102, 110)))
    assert exchange(a)[0]['updatedAt'] == 109
    print('PASS legacy APIs, four collections, account isolation, deletes, retries, validation, concurrent updates')

    def extended(*rows, status=200):
        return call('sync/personal/v2', {'items': rows}, a, status)

    trial = dict(id='t', keyword='午饭', related='零食', since='2026-10-01', until='',
                 days=14, limit=15.0, weekdays=True, perEntry=True, verdict='')
    pay = dict(salary=5000, hours=160, commute=30, costs=100)
    extras = [item('trial', 't', trial), item('chapter', 'ch', dict(id='ch', name='搬家', since='2026-11-30')),
              item('note', 'n', dict(reason='学习', review='值得')), item('pay', 'monthly', pay)]
    assert len(extended(*extras)['items']) == 8 and len(exchange(a)) == 4
    assert len(call('sync/personal/v2', {'items': []}, b)['items']) == 1
    call('sync/personal', {'items': extras}, a, 400)
    for invalid in [item('trial', 't', dict(trial, until='2026-10-15')),
                    item('trial', 't', dict(trial, limit=-1)),
                    item('note','x',dict(reason=1000,review='')),
                    item('chapter','ch',dict(id='ch', name='a', since='2026-02-30')),
                    item('pay','monthly',dict(pay,hours=0))]:
        extended(item('note','bad',dict(reason='',review='测试')), invalid, status=400)
    assert len(extended()['items']) == 8
    print('PASS extended sync, compatibility filtering and validation')
