"""Run only against the disposable localhost fixture with AI_REQUIRE_LOGIN=true and no GLM_API_KEY."""
from urllib.request import Request, urlopen
from urllib.error import HTTPError
import secrets
from personal_sync import BASE, call, register


def stream(task_id, token):
    with urlopen(Request(BASE + 'ai/chat/stream/' + task_id,
                         headers={'Authorization': 'Bearer ' + token}), timeout=10) as response:
        assert 'no-store' in response.headers['Cache-Control']
        return response.read().decode()


if __name__ == '__main__':
    call('ai/chat/task', {'messages': []}, expected=401)
    call('sync/personal/v2', {'items': []}, expected=401)
    request = Request(BASE + 'auth/login', headers={
        'Origin': 'https://frontend.invalid', 'Access-Control-Request-Method': 'POST'},
        method='OPTIONS')
    try:
        with urlopen(request, timeout=5) as response:
            assert 'Access-Control-Allow-Origin' not in response.headers
    except HTTPError as exc:
        assert exc.code == 403

    creds = {'username': 'fixture-' + secrets.token_hex(6), 'password': secrets.token_hex(16)}
    call('auth/register', creds)
    owner = call('auth/login', creds)['token']
    other = register()
    task = call('ai/chat/task', {'messages': [{'role': 'user', 'content': 'test'}]}, owner)
    assert 'event: done' in stream(task, owner)
    assert stream(task, other).startswith('event: expired')
    assert 'event: done' in stream(task, owner)
    print('PASS login, access policy, CORS, authenticated stream isolation and no-store')
