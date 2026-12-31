#!/usr/bin/env node
/**
 * 秒杀压测脚本（零依赖，Node 18+ 原生 fetch）
 *
 * 用途：模拟 N 个用户同时对同一秒杀商品下单，校验「不超卖、不重复下单」，并输出 QPS / 延迟分位。
 *
 * 前置：后端需以压测模式启动（关闭图形验证码与接口限流）：
 *     bash scripts/start-backend.sh --bench
 * 运行：
 *     node scripts/stress-test.js --users 300 --stock 100 --goods 1
 *
 * 流程：管理员重置活动库存 -> N 个用户并发「获取隐藏 path -> do_miaosha」 -> 轮询结果 ->
 *       核对 成功订单数 == 初始库存、订单号无重复、活动剩余库存 == 0。
 */
'use strict';

const args = process.argv.slice(2);
function arg(name, def) {
  const i = args.indexOf('--' + name);
  return i >= 0 && args[i + 1] !== undefined ? args[i + 1] : def;
}

const BASE = arg('base', 'http://127.0.0.1:8088').replace(/\/$/, '');
const USERS = Number(arg('users', 300));
const STOCK = Number(arg('stock', 100));
const GOODS_ID = Number(arg('goods', 1));
const PASSWORD = arg('password', '123456');
const POLL_TIMEOUT_MS = Number(arg('poll-timeout', 20000));
const POLL_INTERVAL_MS = 100;

const pad = (n, w = 2) => String(n).padStart(w, '0');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function http(method, path, body, token) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = 'Bearer ' + token;
  const t0 = performance.now();
  try {
    const res = await fetch(BASE + path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const json = await res.json().catch(() => ({ code: -1, message: '响应不是合法 JSON' }));
    return { ...json, ms: performance.now() - t0 };
  } catch (e) {
    return { code: -1, message: '网络错误: ' + e.message, ms: performance.now() - t0 };
  }
}

function fmtDateTime(d) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ` +
    `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function percentile(sorted, p) {
  if (!sorted.length) return 0;
  const idx = Math.min(sorted.length - 1, Math.max(0, Math.ceil(p * sorted.length) - 1));
  return sorted[idx];
}

function stats(latencies) {
  if (!latencies.length) return null;
  const sorted = [...latencies].sort((a, b) => a - b);
  const sum = sorted.reduce((a, b) => a + b, 0);
  return {
    count: sorted.length,
    avg: sum / sorted.length,
    p50: percentile(sorted, 0.5),
    p95: percentile(sorted, 0.95),
    p99: percentile(sorted, 0.99),
    max: sorted[sorted.length - 1],
  };
}

const CODE_DESC = {
  0: '成功进入排队',
  1105: '商品已售罄',
  1106: '重复秒杀',
  1107: '验证码错误',
  1108: '秒杀地址无效',
  1109: '请求过于频繁(限流)',
  401: '未登录',
};

function bump(map, key) {
  map.set(key, (map.get(key) || 0) + 1);
}

async function login(username, password) {
  return http('POST', '/api/auth/login', { username, password });
}

/** 前 100 个用户使用内置 test01~test100，其余自动注册 bench001... */
async function prepareUser(i) {
  const username = i <= 100 ? `test${pad(i)}` : `bench${pad(i, 3)}`;
  let r = await login(username, PASSWORD);
  if (r.code === 0) return r.data.token;
  r = await http('POST', '/api/auth/register', { username, password: PASSWORD, nickname: username });
  if (r.code === 0) return r.data.token;
  throw new Error(`准备用户 ${username} 失败: [${r.code}] ${r.message}`);
}

async function main() {
  console.log('============================================================');
  console.log(` 秒杀压测  base=${BASE}  用户数=${USERS}  库存=${STOCK}  商品=${GOODS_ID}`);
  console.log('============================================================');

  // 0) 管理员登录，查找活动
  const admin = await login('admin', 'admin123');
  if (admin.code !== 0) {
    throw new Error(`管理员登录失败（${admin.code} ${admin.message}），请确认后端已启动并完成初始化`);
  }
  const list = await http('GET', '/api/miaosha/list');
  const activity = (list.data || []).find((x) => x.goodsId === GOODS_ID);
  if (!activity) {
    throw new Error(`未找到商品 ${GOODS_ID} 的秒杀活动`);
  }

  // 1) 重置活动：清订单 + 重置库存 + 确保活动处于进行中
  const now = Date.now();
  const reset = await http('POST', `/api/admin/miaosha/${activity.id}/reset`, {
    stock: STOCK,
    startDate: fmtDateTime(new Date(now - 3600 * 1000)),
    endDate: fmtDateTime(new Date(now + 24 * 3600 * 1000)),
  }, admin.data.token);
  if (reset.code !== 0) {
    throw new Error(`重置活动失败（${reset.code} ${reset.message}）`);
  }
  console.log(`[1/5] 活动 #${activity.id}「${activity.goodsName}」已重置：库存=${STOCK}，活动时间=进行中`);

  // 2) 准备用户（分批并发登录 / 自动注册）
  const tPrepare = performance.now();
  const tokens = new Array(USERS);
  const BATCH = 40;
  for (let i = 0; i < USERS; i += BATCH) {
    const tasks = [];
    for (let j = i; j < Math.min(i + BATCH, USERS); j++) {
      tasks.push(prepareUser(j + 1).then((t) => { tokens[j] = t; }));
    }
    await Promise.all(tasks);
  }
  console.log(`[2/5] 已准备 ${USERS} 个用户（登录/注册），耗时 ${Math.round(performance.now() - tPrepare)} ms`);

  // 3) 压测模式检查：验证码必须已关闭
  const probe = await http('POST', '/api/miaosha/path', { goodsId: GOODS_ID }, tokens[0]);
  if (probe.code !== 0) {
    throw new Error(`获取秒杀地址失败（${probe.code} ${probe.message}）。` +
      `请使用 "bash scripts/start-backend.sh --bench" 以压测模式启动后端（关闭图形验证码与限流）`);
  }
  console.log('[3/5] 压测模式检查通过（验证码已关闭），开始并发秒杀...');

  // 4) 并发秒杀：每个用户先取隐藏 path，再立即 do_miaosha
  const doLatencies = [];
  const pathLatencies = [];
  const codeCounts = new Map();
  let pathFailures = 0;
  const queued = [];

  const t0 = performance.now();
  await Promise.all(tokens.map(async (token, idx) => {
    const pr = await http('POST', '/api/miaosha/path', { goodsId: GOODS_ID }, token);
    pathLatencies.push(pr.ms);
    if (pr.code !== 0) {
      pathFailures++;
      bump(codeCounts, pr.code);
      return;
    }
    const dr = await http('POST', `/api/miaosha/${pr.data}/do_miaosha`, { goodsId: GOODS_ID }, token);
    doLatencies.push(dr.ms);
    bump(codeCounts, dr.code);
    if (dr.code === 0) queued.push({ idx, token });
  }));
  const fireElapsed = performance.now() - t0;

  // 5) 轮询结果：等待异步消费者全部落库
  const tPoll = performance.now();
  const successOrders = [];
  let failed = 0;
  let pending = 0;
  await Promise.all(queued.map(async ({ token }) => {
    const deadline = Date.now() + POLL_TIMEOUT_MS;
    while (Date.now() < deadline) {
      const r = await http('GET', `/api/miaosha/result?goodsId=${GOODS_ID}`, undefined, token);
      if (r.code === 0 && r.data) {
        if (r.data.status === 1) {
          successOrders.push(r.data.orderId);
          return;
        }
        if (r.data.status === 2) {
          failed++;
          return;
        }
      }
      await sleep(POLL_INTERVAL_MS);
    }
    pending++;
  }));
  const pollElapsed = performance.now() - tPoll;

  // 6) 核对结果
  const detail = await http('GET', `/api/miaosha/detail/${GOODS_ID}`);
  const stockAfter = detail.code === 0 && detail.data ? detail.data.stockCount : -1;
  const uniqueOrders = new Set(successOrders).size;

  const doStats = stats(doLatencies);
  const pathStats = stats(pathLatencies);
  const qps = fireElapsed > 0 ? (doLatencies.length / (fireElapsed / 1000)) : 0;
  const successQps = fireElapsed > 0 ? (successOrders.length / (fireElapsed / 1000)) : 0;

  console.log('[4/5] 并发秒杀完成');
  console.log('------------------------------------------------------------');
  console.log(` 并发用户数            : ${USERS}`);
  console.log(` 发起秒杀请求数        : ${doLatencies.length}（path 获取失败 ${pathFailures}）`);
  console.log(` 秒杀阶段总耗时        : ${Math.round(fireElapsed)} ms`);
  console.log(` 下单接口吞吐(QPS)     : ${qps.toFixed(1)} req/s`);
  if (doStats) {
    console.log(` do_miaosha 延迟(ms)   : avg=${doStats.avg.toFixed(1)}  p50=${doStats.p50.toFixed(1)}  p95=${doStats.p95.toFixed(1)}  p99=${doStats.p99.toFixed(1)}  max=${doStats.max.toFixed(1)}`);
  }
  if (pathStats) {
    console.log(` path 接口延迟(ms)     : avg=${pathStats.avg.toFixed(1)}  p50=${pathStats.p50.toFixed(1)}  p95=${pathStats.p95.toFixed(1)}  p99=${pathStats.p99.toFixed(1)}  max=${pathStats.max.toFixed(1)}`);
  }
  console.log(' 响应码分布            :');
  [...codeCounts.entries()].sort((a, b) => b[1] - a[1]).forEach(([code, count]) => {
    console.log(`   - code ${String(code).padStart(4)} (${CODE_DESC[code] || '其他'}) : ${count}`);
  });
  console.log(` 进入排队人数          : ${queued.length}`);
  console.log(` 异步落库等待耗时      : ${Math.round(pollElapsed)} ms`);
  console.log('------------------------------------------------------------');
  console.log(`[5/5] 结果校验`);
  console.log(` 秒杀成功订单数        : ${successOrders.length}（期望 = 库存 ${STOCK}）`);
  console.log(` 唯一订单号数          : ${uniqueOrders}（期望 = ${STOCK}，校验无重复订单）`);
  console.log(` 排队失败 / 仍排队     : ${failed} / ${pending}`);
  console.log(` 活动剩余库存(实时)    : ${stockAfter}（期望 = 0）`);
  console.log(` 有效吞吐(成功单/秒)   : ${successQps.toFixed(1)} orders/s`);

  // 6) 显式触发一次 Redis ↔ DB 库存对账，校验最终一致（不一致时后端会以 DB 为准 repair 并写 REPAIR 流水）
  const rec = await http('POST', '/api/admin/reconcile', { goodsId: GOODS_ID }, admin.data.token);
  let reconcileOk = false;
  let reconcileText;
  if (rec.code === 0 && Array.isArray(rec.data) && rec.data[0]) {
    const rp = rec.data[0];
    reconcileOk = rp.finalConsistent === true;
    reconcileText = `Redis=${rp.redisKeyExists ? rp.redisAvailable : '缺失'}，DB with_hold=${rp.dbWithHold}，` +
      `DB remain=${rp.dbRemain}，diff=${rp.diff === null ? '-' : rp.diff}` +
      (rp.repaired ? `，已修复为 ${rp.repairedTo}（REPAIR 流水 ${rp.repairBizId}）` : '，无需修复');
  } else {
    reconcileText = `对账接口失败：${rec.message || rec.code}`;
  }
  console.log('------------------------------------------------------------');
  console.log(`[6/6] 对账（POST /api/admin/reconcile）`);
  console.log(` ${reconcileText}`);

  const checks = [
    ['不超卖（成功订单数 == 初始库存）', successOrders.length === STOCK],
    ['无重复订单（订单号唯一）', uniqueOrders === STOCK],
    ['库存清零（剩余库存 == 0）', stockAfter === 0],
    ['所有排队请求均已落库（无挂起）', pending === 0 && failed === 0],
    ['对账最终一致（Redis == DB with_hold_quantity）', reconcileOk],
  ];
  let pass = true;
  for (const [name, ok] of checks) {
    console.log(` ${ok ? '✅ PASS' : '❌ FAIL'}  ${name}`);
    if (!ok) pass = false;
  }
  console.log('============================================================');
  console.log(pass ? ' 压测结论：PASS，秒杀系统在并发下保持不超卖、不重复下单 ✅' : ' 压测结论：FAIL ❌');
  process.exit(pass ? 0 : 1);
}

main().catch((e) => {
  console.error('');
  console.error('压测中止: ' + e.message);
  process.exit(1);
});
