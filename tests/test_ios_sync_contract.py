"""用真实 Flask 响应检查 iOS 生产同步模型，不访问网络或真实账号。"""
import importlib.util
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from flask import Flask


ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('ios_sync_contract', ROOT / 'musicdl/web/sync.py')
sync = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sync)


@unittest.skipUnless(shutil.which('swiftc'), '需要 Swift 编译器执行跨端契约回归')
class IOSSyncContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temporary = tempfile.TemporaryDirectory(prefix='soundflow-sync-contract-')
        cls.addClassCleanup(cls.temporary.cleanup)
        cls.binary = Path(cls.temporary.name) / 'sync-create-regression'
        subprocess.run([
            'swiftc', '-swift-version', '6',
            str(ROOT / 'ios/Sources/SoundFlow/Models.swift'),
            str(ROOT / 'ios/Tests/SyncCreateRegression.swift'),
            '-o', str(cls.binary),
        ], check=True, capture_output=True, text=True)

    def check_response(self, ttl, number):
        app = Flask(__name__)
        app.register_blueprint(sync.create_sync_blueprint(lambda req: {
            'base_url': 'https://example.invalid/soundflow/',
            'env_type': 'test', 'badge_text': '测试同步',
        }, sync.SyncSessions(ttl=ttl)))
        with patch.object(sync.secrets, 'randbelow', return_value=number):
            response = app.test_client().post('/api/sync/create', json={
                'playlists': [{'name': '契约回归', 'tracks': [{'song_name': '测试曲目'}]}],
                'preferences': {},
            })
        self.assertEqual(response.status_code, 200)
        payload = response.get_json()
        self.assertEqual(payload['sync_code'], f'{number:06d}')
        self.assertEqual(payload['expires_in'], ttl)
        self.assertEqual(payload['sync_url'], 'https://example.invalid/soundflow/#sync=' + payload['token'])
        fixture = Path(self.temporary.name) / 'response.json'
        fixture.write_bytes(response.data)
        result = subprocess.run([str(self.binary), str(fixture)], check=True, capture_output=True, text=True)
        self.assertIn('通过：', result.stdout)

    def test_leading_zero_and_default_ttl(self):
        self.check_response(ttl=900, number=7)

    def test_custom_ttl_and_regular_code(self):
        self.check_response(ttl=137, number=654321)


if __name__ == '__main__':
    unittest.main()
