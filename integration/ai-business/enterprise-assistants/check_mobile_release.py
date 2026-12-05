"""Exercise mobile publishing in disposable test tenants and restore the original configuration."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from copy import deepcopy
import json
from pathlib import Path
import sys
from uuid import uuid4

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'creation/acceptance'))
from verify import Staff


def check(portal, accounts):
    root = '/ai-platform/mobile-app'
    staff = {name: Staff(portal, accounts[name]).http for name in ('a-studio', 'a-operator', 'a-staff', 'b-studio')}
    def call(name, method, path, expected=0, **kwargs):
        response = staff[name].request(method, root + path, **kwargs).json()
        assert response['code'] == expected, (method, path, response.get('code'), response.get('msg'))
        return response.get('data')

    original = call('a-studio', 'GET', '/settings')
    b = call('b-studio', 'GET', '/settings')
    options = call('a-studio', 'GET', '/assistants')
    assert 'helpdesk' in options
    form = deepcopy(original['settings'])
    form.update(name='验收-' + uuid4().hex[:8], homeAssistant='helpdesk', agreement='合成用户协议',
                privacy='合成隐私文本', shortcuts=[{'label':'服务台','target':'assistant:helpdesk'}])
    form['android'] = dict(latest=120, minimum=105, rollout=0, url='https://example.com/test-release', notes='合成版本')
    form['ios'] = dict(latest=200, minimum=0, rollout=100, url='https://example.com/test-ios', notes='')
    version = original['revision']
    def publish(settings, base, who='a-studio', expected=0):
        return call(who, 'POST', '/publish', expected, json=dict(baseRevision=base, settings=settings))
    call('a-staff', 'GET', '/settings', 403)
    call('a-operator', 'GET', '/settings')
    publish(form, version, 'a-operator', 403)
    for invalid in (dict(homeAssistant='unknown-tenant-agent'), dict(logo='file:///test'),
                    dict(shortcuts=[dict(target='assistant:unknown', label='other')]),
                    dict(android={**form['android'], 'minimum':130})):
        publish({**form, **invalid}, version, expected=400)
    written = None
    try:
        def race(label):
            body = {**form,'welcome':label}
            r = staff['a-studio'].post(root+'/publish',json=dict(baseRevision=version,settings=body)).json()
            return r['code'],body
        with ThreadPoolExecutor(2) as pool:
            outcomes = list(pool.map(race, ('配置甲','配置乙')))
        assert sorted(code for code,_ in outcomes) == [0,409], outcomes
        written = version + 1
        winner = next(body for code,body in outcomes if code==0)
        assert publish(winner, version)['revision'] == written
        assert call('a-studio','GET','/settings',params={'revision':written})['settings'] == winner
        assert call('a-studio','GET','/history')[0]['revision'] == written
        assert call('b-studio','GET','/settings') == b
        for channel,build,action in [('android',100,'required'),('android',110,'none'),('ios',100,'available'),
                                     ('ios',200,'none'),('h5',0,'none'),('weixin',0,'none')]:
            client=call('a-staff','GET','/client',params=dict(channel=channel,build=build))
            assert (client['name'], client['update']['action']) == (winner['name'],action)
        assert httpx.get(portal.rstrip('/')+'/admin-api'+root+'/legal/agreement',
                         headers={'tenant-id':str(accounts['a-staff']['tenantId'])}).json()['data'] == winner['agreement']
        assert call('b-studio','GET','/legal/agreement') == b['settings']['agreement']
        assert call('a-staff','GET','/client',params={'channel':'h5'})['shortcuts'] == form['shortcuts']
        print('PASS: publisher/reader/employee, concurrent edits, replay, tenant isolation, legal text, channels and history')
    finally:
        if written is not None:
            restored=publish(original['settings'],written)
            assert restored['settings'] == original['settings']
            print('Restored starting settings in revision',restored['revision'])


if __name__ == '__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--portal', required=True)
    p.add_argument('--accounts', required=True,type=Path)
    args=p.parse_args()
    check(args.portal,json.loads(args.accounts.read_text()))
