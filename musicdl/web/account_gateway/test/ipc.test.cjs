const { test } = require('node:test');
const assert = require('node:assert/strict');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const readline = require('node:readline');

test('真实管道协议：设备隔离、旧修订拒绝、无多余 stdout', async () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'sf-ipc-'));
  const process = spawn(global.process.execPath, [path.join(__dirname, '../main.cjs')], { env: { ...global.process.env, SOUNDFLOW_ACCOUNT_STATE: directory }, stdio: ['pipe', 'pipe', 'pipe'] });
  const lines = readline.createInterface({ input: process.stdout }), pending = new Map();
  lines.on('line', line => {
    const message = JSON.parse(line);
    const resolve = pending.get(message.id);
    assert.ok(resolve, 'stdout 只允许包含已请求的协议消息');
    pending.delete(message.id); resolve(message);
  });
  let serial = 0;
  function call(scope, platform, op, args = {}) {
    return new Promise((resolve, reject) => {
      const id = String(++serial), timer = setTimeout(() => reject(Error('协议超时')), 10000);
      pending.set(id, result => { clearTimeout(timer); resolve(result); });
      process.stdin.write(JSON.stringify({ id, scope, platform, op, args }) + '\n');
    });
  }
  try {
    const one = 'a'.repeat(32), two = 'b'.repeat(32);
    const responses = await Promise.all([call(one, 'netease', 'status', { revision: 7 }), call(two, 'qq', 'status', { revision: 0 })]);
    assert.deepEqual(responses.map(r => r.result.profile), [null, null]);
    assert.equal((await call(one, 'netease', 'status', { revision: 6 })).status, 409);
    assert.equal((await call(two, 'qq', 'logout', { revision: 1 })).error, undefined);
    for (const platform of ['kugou', 'qishui']) {
      const states = await Promise.all([call(one, platform, 'status'), call(two, platform, 'status')]);
      assert.deepEqual(states.map(r => r.result.profile), [null, null]);
      assert.equal((await call(one, platform, 'logout')).error, undefined);
    }
  } finally {
    process.kill(); lines.close(); fs.rmSync(directory, { recursive: true });
  }
});
