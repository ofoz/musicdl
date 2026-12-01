'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

// 每个设备、平台各一份加密文件；文件名不含平台账号或凭据。
class Vault {
  constructor(directory) {
    this.directory = directory;
    fs.mkdirSync(directory, { recursive: true, mode: 0o700 });
    fs.chmodSync(directory, 0o700);
    const keyPath = path.join(directory, 'gateway.key');
    try { fs.writeFileSync(keyPath, crypto.randomBytes(32), { flag: 'wx', mode: 0o600 }); }
    catch (e) { if (e.code !== 'EEXIST') throw e; }
    this.key = fs.readFileSync(keyPath);
    if (this.key.length !== 32) throw new Error('invalid vault key');
  }
  file(scope, platform) {
    if (!/^[a-f0-9]{32}$/.test(scope) || !['netease', 'qq', 'kugou', 'qishui'].includes(platform)) throw new Error('invalid scope');
    return path.join(this.directory, `${scope}-${platform}.enc`);
  }
  load(scope, platform) {
    const file = this.file(scope, platform);
    if (!fs.existsSync(file)) return {};
    const data = fs.readFileSync(file);
    const cipher = crypto.createDecipheriv('aes-256-gcm', this.key, data.subarray(0, 12));
    cipher.setAAD(Buffer.from(`${scope}:${platform}`));
    cipher.setAuthTag(data.subarray(12, 28));
    return JSON.parse(Buffer.concat([cipher.update(data.subarray(28)), cipher.final()]).toString());
  }
  save(scope, platform, value) {
    const iv = crypto.randomBytes(12);
    const cipher = crypto.createCipheriv('aes-256-gcm', this.key, iv);
    cipher.setAAD(Buffer.from(`${scope}:${platform}`));
    const encrypted = Buffer.concat([cipher.update(JSON.stringify(value)), cipher.final()]);
    const file = this.file(scope, platform), temp = `${file}.${crypto.randomBytes(8).toString('hex')}.tmp`;
    fs.writeFileSync(temp, Buffer.concat([iv, cipher.getAuthTag(), encrypted]), { mode: 0o600 });
    fs.renameSync(temp, file);
  }
}
module.exports = { Vault };
