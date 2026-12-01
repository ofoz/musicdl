'use strict';
// 协议库可能把包含请求上下文的错误写入 console，禁用这些日志。
for (const name of ['log', 'info', 'debug', 'warn', 'error']) console[name] = () => {};
process.env.LOG_LEVEL = 'silent';
delete process.env.NETEASE_COOKIE;
// 本进程只支持酷狗标准版，避免宿主的概念版环境变量改变签名和授权。
delete process.env.platform;
const readline = require('node:readline');
const { Vault } = require('./vault.cjs');
const { Netease, QQ, PublicError } = require('./providers.cjs');
const { Kugou, Qishui } = require('./providers2.cjs');
const providerTypes = { netease: Netease, qq: QQ, kugou: Kugou, qishui: Qishui };
const vault = new Vault(process.env.SOUNDFLOW_ACCOUNT_STATE);
const providers = new Map(), queues = new Map(), intents = new Map(), revisions = new Map();
async function dispatch(message) {
  const { scope, platform, op, args = {} } = message;
  vault.file(scope, platform);
  if (!['start', 'poll', 'cancel', 'status', 'logout', 'playlists', 'tracks'].includes(op)) throw new PublicError('不支持的操作', 400);
  const key = `${scope}:${platform}`;
  if (Number.isSafeInteger(args.revision) && args.revision < (revisions.get(key) || 0)) throw new PublicError('账号请求已更新，请重试', 409);
  if (message.intent !== intents.get(key) && op !== 'logout' && op !== 'cancel') throw new PublicError('账号请求已更新，请重试', 409);
  if (!providers.has(key)) {
    const state = vault.load(scope, platform), save = () => vault.save(scope, platform, state);
    providers.set(key, new providerTypes[platform](state, save));
  }
  const provider = providers.get(key);
  provider.lastAccess = Date.now();
  return provider[op](...(op === 'tracks' ? [String(args.id), Number(args.offset) || 0] : ['poll', 'cancel'].includes(op) ? [args.id] : op === 'start' ? [args.channel] : []));
}
const send = value => process.stdout.write(JSON.stringify(value) + '\n');
const input = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
input.on('line', line => {
  let message;
  try { message = JSON.parse(line); } catch { return; }
  const key = `${message.scope}:${message.platform}`;
  const revision = message.args?.revision;
  if (Number.isSafeInteger(revision)) {
    if (revision < (revisions.get(key) || 0)) {
      send({ id: message.id, error: '账号操作已更新，请重试', status: 409 }); return;
    }
    revisions.set(key, revision);
  }
  if (['start', 'logout', 'cancel'].includes(message.op)) {
    // 在输入时撤销旧授权，不能排在网络轮询结束之后才取消。
    const provider = providers.get(key);
    const matches = message.op !== 'cancel' || provider?.pending?.id === message.args?.id;
    if (matches) {
      intents.set(key, (intents.get(key) || 0) + 1);
      if (provider) void provider.cancel(message.op === 'cancel' ? message.args?.id : undefined);
    }
  }
  if (!intents.has(key)) intents.set(key, 0);
  message.intent = intents.get(key);
  const operation = (queues.get(key) || Promise.resolve()).then(() => dispatch(message));
  const settled = operation.then(result => send({ id: message.id, result: result ?? {} }), error => {
    const status = error instanceof PublicError ? error.status : error.httpStatus === 401 || error.name === 'AuthCredentialRejectedError' ? 401 : 502;
    send({ id: message.id, error: error instanceof PublicError ? error.message : status === 401 ? '平台登录已失效，请重新扫码连接' : '平台请求失败，请稍后重试', status });
  });
  queues.set(key, settled);
  settled.finally(() => { if (queues.get(key) === settled) queues.delete(key); });
});
input.on('close', () => process.exit(0));
// 清理到期扫码监听，不等待下一次用户请求。
setInterval(() => {
  for (const [key, p] of providers) {
    if (p.pending?.expires < Date.now()) void p.cancel();
    if (!p.pending && !queues.has(key) && p.lastAccess < Date.now() - 1800000) providers.delete(key);
  }
}, 15000).unref();
