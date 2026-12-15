import http from 'k6/http';
import { check, sleep } from 'k6';
import exec from 'k6/execution';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8089/core-gateway';
const ORDER_COUNT = Number(__ENV.ORDER_COUNT || 10000);
const VUS = Number(__ENV.VUS || 5);
const ORDER_ID_START = Number(__ENV.ORDER_ID_START || Date.now());
const REQUEST_TIMEOUT = __ENV.REQUEST_TIMEOUT || '15s';
const MAX_DURATION = __ENV.MAX_DURATION || '30m';
const PAUSE_SECONDS = __ENV.PAUSE_SECONDS === undefined
  ? 0.2
  : Number(__ENV.PAUSE_SECONDS);
const ALLOW_HIGH_LOAD = __ENV.ALLOW_HIGH_LOAD === 'true';

if (!Number.isSafeInteger(ORDER_COUNT) || ORDER_COUNT < 1) {
  throw new Error('ORDER_COUNT must be a positive safe integer');
}
if (!Number.isSafeInteger(VUS) || VUS < 1) {
  throw new Error('VUS must be a positive safe integer');
}
if (VUS > 10 && !ALLOW_HIGH_LOAD) {
  throw new Error('VUS above 10 requires ALLOW_HIGH_LOAD=true; ramp up gradually');
}
if (!Number.isFinite(PAUSE_SECONDS) || PAUSE_SECONDS < 0) {
  throw new Error('PAUSE_SECONDS must be a non-negative number');
}
if (!Number.isSafeInteger(ORDER_ID_START) || ORDER_ID_START < 1) {
  throw new Error('ORDER_ID_START must be a positive safe integer');
}
if (!Number.isSafeInteger(ORDER_ID_START + ORDER_COUNT - 1)) {
  throw new Error('ORDER_ID_START and ORDER_COUNT exceed the safe order ID range');
}

export const options = {
  discardResponseBodies: false,

  scenarios: {
    orders: {
      executor: 'shared-iterations',
      vus: VUS,
      iterations: ORDER_COUNT,
      maxDuration: MAX_DURATION,
    },
  },

  thresholds: {
    http_req_duration: [
      'p(95)<6000',
      'p(99)<6000',
    ],
    http_req_failed: [
      'rate<0.01',
    ],
    checks: ['rate>0.99'],
  },

  summaryTrendStats: [
    'min',
    'avg',
    'med',
    'p(90)',
    'p(95)',
    'p(99)',
    'max',
  ],
};

export default function () {
  const iteration = exec.scenario.iterationInTest;
  const orderId = ORDER_ID_START + iteration;

  const payload = JSON.stringify({
    orderId,
    userId: 5,
    tradeSide: iteration % 2 === 0 ? 'BUY' : 'SELL',
    orderType: 'LIMIT',
    pair: 'BTC_EURO',
    marketType: 'SPOT',
    quantity: 6,
    price: 800,
  });

  const params = {
    headers: {
      'Content-Type': 'application/json',
      Accept: 'application/json',
    },
    timeout: REQUEST_TIMEOUT,
  };

  const res = http.post(
      `${BASE_URL}/api/v1/me/orders`,
      payload,
      params,
  );

  let responseBody = null;
  try {
    responseBody = res.json();
  } catch (error) {
    responseBody = null;
  }

  check(res, {
    'status is 200': (r) => r.status === 200,
    'response body is valid JSON': () => responseBody !== null,
    'order response has no error': () =>
      responseBody !== null && responseBody.errorCode === 0,
    'response order id matches request': () =>
      responseBody !== null && responseBody.id === orderId,
  });

  if (PAUSE_SECONDS > 0) {
    sleep(PAUSE_SECONDS);
  }
}
