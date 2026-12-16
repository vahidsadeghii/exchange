import http from 'k6/http';
import { check, sleep } from 'k6';
import exec from 'k6/execution';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8070/oms';
const BEARER_TOKEN = __ENV.BEARER_TOKEN;
const ORDER_COUNT = Number(__ENV.ORDER_COUNT || 10);
const VUS = Number(__ENV.VUS || 1);
const PAUSE_SECONDS = Number(__ENV.PAUSE_SECONDS || 0.2);
const REQUEST_TIMEOUT = __ENV.REQUEST_TIMEOUT || '15s';

if (!BEARER_TOKEN) {
  throw new Error('BEARER_TOKEN is required');
}
if (!Number.isSafeInteger(ORDER_COUNT) || ORDER_COUNT < 1) {
  throw new Error('ORDER_COUNT must be a positive safe integer');
}
if (!Number.isSafeInteger(VUS) || VUS < 1) {
  throw new Error('VUS must be a positive safe integer');
}
if (!Number.isFinite(PAUSE_SECONDS) || PAUSE_SECONDS < 0) {
  throw new Error('PAUSE_SECONDS must be a non-negative number');
}

export const options = {
  discardResponseBodies: false,
  scenarios: {
    omsOrders: {
      executor: 'shared-iterations',
      vus: VUS,
      iterations: ORDER_COUNT,
      maxDuration: '30m',
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<6000', 'p(99)<6000'],
    http_req_failed: ['rate<0.01'],
    checks: ['rate>0.99'],
  },
};

export default function () {
  const iteration = exec.scenario.iterationInTest;
  const payload = JSON.stringify({
    oldOrderId: null,
    assetType: __ENV.ASSET_TYPE || 'EUR',
    tradePair: __ENV.TRADE_PAIR || 'BTC_EURO',
    orderType: __ENV.ORDER_TYPE || 'LIMIT',
    tradeSide: iteration % 2 === 0 ? 'BUY' : 'SELL',
    marketType: __ENV.MARKET_TYPE || 'SPOT',
    quantity: Number(__ENV.QUANTITY || 6),
    price: Number(__ENV.PRICE || 800),
    expireDays: Number(__ENV.EXPIRE_DAYS || 7),
  });

  const response = http.post(
    `${BASE_URL}/api/v1/orders`,
    payload,
    {
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
        Authorization: `Bearer ${BEARER_TOKEN}`,
      },
      timeout: REQUEST_TIMEOUT,
    }
  );

  let body = null;
  try {
    body = response.json();
  } catch (error) {
    body = null;
  }

  check(response, {
    'OMS status is 200': (r) => r.status === 200,
    'OMS response is valid JSON': () => body !== null,
    'OMS order id is present': () =>
      body !== null &&
      Number.isSafeInteger(body.id) &&
      body.id > 0,
  });

  if (PAUSE_SECONDS > 0) {
    sleep(PAUSE_SECONDS);
  }
}
