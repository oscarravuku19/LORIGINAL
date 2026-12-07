import { api, unwrap } from '../lib/http';
import { asObj, listOf, num, pick, str, bool, isObj } from '../lib/tolerant';
import type { ApiEnvelope } from '../types/api';
import type { BrokerAccountView, BrokerDealView, BrokerPositionView } from '../types/ops';

// Read-only broker state relayed by Java from the Python service (INTEGRATION_CONTRACT sections 4 and 5).
// Accepts both the Python snake_case keys and camelCase.

export function toAccount(raw: unknown): BrokerAccountView {
  const o = asObj(raw);
  return {
    login: num(pick(o, 'login')),
    server: str(pick(o, 'server')),
    company: str(pick(o, 'company')),
    currency: str(pick(o, 'currency')),
    balance: num(pick(o, 'balance')),
    equity: num(pick(o, 'equity')),
    margin: num(pick(o, 'margin')),
    marginFree: num(pick(o, 'margin_free', 'marginFree')),
    marginLevel: num(pick(o, 'margin_level', 'marginLevel')),
    leverage: num(pick(o, 'leverage')),
    tradeMode: str(pick(o, 'trade_mode', 'tradeMode')),
    tradeAllowed: bool(pick(o, 'trade_allowed', 'tradeAllowed')),
  };
}

export function toPosition(raw: unknown): BrokerPositionView | null {
  const o = asObj(raw);
  const ticket = num(pick(o, 'ticket'));
  const symbol = str(pick(o, 'symbol'));
  if (ticket === null || !symbol) return null;
  return {
    ticket,
    symbol,
    type: str(pick(o, 'type', 'side')) ?? '—',
    volume: num(pick(o, 'volume')),
    priceOpen: num(pick(o, 'price_open', 'priceOpen')),
    sl: num(pick(o, 'sl', 'stopLoss')),
    tp: num(pick(o, 'tp', 'takeProfit')),
    priceCurrent: num(pick(o, 'price_current', 'priceCurrent')),
    profit: num(pick(o, 'profit')),
    swap: num(pick(o, 'swap')),
    timeRaw: num(pick(o, 'time_raw', 'timeRaw')),
    magic: num(pick(o, 'magic')),
    comment: str(pick(o, 'comment')),
  };
}

export function toDeal(raw: unknown): BrokerDealView | null {
  const o = asObj(raw);
  const ticket = num(pick(o, 'ticket'));
  const symbol = str(pick(o, 'symbol'));
  if (ticket === null || !symbol) return null;
  return {
    ticket,
    order: num(pick(o, 'order')),
    positionId: num(pick(o, 'position_id', 'positionId')),
    symbol,
    type: str(pick(o, 'type')) ?? '—',
    entry: str(pick(o, 'entry')) ?? '—',
    volume: num(pick(o, 'volume')),
    price: num(pick(o, 'price')),
    profit: num(pick(o, 'profit')) ?? 0,
    commission: num(pick(o, 'commission')) ?? 0,
    swap: num(pick(o, 'swap')) ?? 0,
    fee: num(pick(o, 'fee')) ?? 0,
    timeRaw: num(pick(o, 'time_raw', 'timeRaw')),
    magic: num(pick(o, 'magic')),
    comment: str(pick(o, 'comment')),
  };
}

export async function getBrokerAccount(): Promise<BrokerAccountView> {
  const data = unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/broker/account'));
  if (!isObj(data)) throw new Error('Broker account response was empty.');
  return toAccount(data);
}

export async function getBrokerPositions(): Promise<BrokerPositionView[]> {
  const data = unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/broker/positions'));
  return listOf(data, 'positions').map(toPosition).filter((p): p is BrokerPositionView => p !== null);
}

/** Deals in a UTC window (ISO-8601). */
export async function getBrokerDeals(from: string, to: string): Promise<BrokerDealView[]> {
  const data = unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/broker/deals', { params: { from, to } }));
  return listOf(data, 'deals').map(toDeal).filter((d): d is BrokerDealView => d !== null);
}
