"""Exercise three managed spaces through the Yudao gateway with two synthetic employees."""
import argparse
import json
import sys
import time
from pathlib import Path
from uuid import uuid4

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'creation/acceptance'))
from verify import Staff


def check(portal, accounts):
    actor, peer = (Staff(portal, accounts[key]).http for key in ('employee1', 'employee2'))
    cases = {
        'studio': ('/studio/api/v1/agents/sessions', {'agent_id': 'default-chatbot', 'input': '请回复 YD-208'}),
        'assistant': ('/assistants/support/sessions', {'text': '请回复 YD-208'}),
        'creation': ('/creation/works', {'kind': 'writing', 'title': '通知', 'source': '项目编号 YD-208，即日完成。',
                                        'style': '商务回复', 'instructions': '保留编号。'}),
    }
    sessions = {}
    for space, (path, payload) in cases.items():
        path = '/ai-platform' + path
        result = actor.post(path, json=payload, headers={'Idempotency-Key': str(uuid4())})
        result.raise_for_status()
        body = result.json()
        assert body.get('code', 0) == 0
        value = body.get('data', body)
        session = value['id'] if isinstance(value, dict) else value
        sessions[space] = session
        deadline = time.monotonic() + 180
        while time.monotonic() < deadline:
            body = actor.get(path + '/' + session).raise_for_status().json()
            state = body.get('data', body)['status']
            if state == 'completed':
                break
            assert state not in ('failed', 'cancelled'), (space, state)
            time.sleep(1)
        else:
            raise AssertionError(f'{space} timed out')
        denied = peer.get(path + '/' + session)
        assert denied.status_code in (403, 404) or denied.json().get('code') in (403, 404)
    deadline = time.monotonic() + 90
    while time.monotonic() < deadline:
        offset, found = 0, set()
        while True:
            result = actor.get('/ai-platform/usage/mine', params={'offset': offset}).raise_for_status().json()
            assert result['code'] == 0
            rows = result['data']
            for row in rows:
                if sessions.get(row['app']) == row['sessionId'] and row['totalTokens'] is not None and row['agent']:
                    found.add(row['app'])
            if len(rows) < 100:
                break
            offset += 100
        if found == set(cases):
            return
        time.sleep(1)
    raise AssertionError(f'Missing usage for {set(cases) - found}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--portal', required=True)
    parser.add_argument('--accounts', type=Path, required=True)
    args = parser.parse_args()
    check(args.portal, json.loads(args.accounts.read_text()))
    print('Studio, assistant and creation completed; matched usage and employee isolation passed.')
