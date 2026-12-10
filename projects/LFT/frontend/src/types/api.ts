/**
 * TypeScript mirrors of the Java backend DTOs (com.loriginal.lft.*.dto) and the
 * Python service models. Field names match the JSON produced by Jackson / Pydantic.
 * Java Instant -> ISO-8601 string. Java BigDecimal -> JSON number. Python Decimal -> string.
 */

export type IsoInstant = string;

/** com.loriginal.lft.common.ApiResponse */
export interface ApiEnvelope<T> {
  success: boolean;
  message: string;
  data: T | null;
  timestamp: IsoInstant;
}

// ── Accounts ────────────────────────────────────────────────────────────────

/** AuthenticatedUserResponse / RegisterResponse */
export interface UserProfile {
  id: string;
  email: string;
  firstName: string;
  lastName: string;
  role: string;
  createdAt: IsoInstant;
}

/** LoginResponse (also returned by /refresh) */
export interface LoginResponse {
  tokenType: string;
  accessToken: string;
  expiresInSeconds: number;
  refreshToken: string;
  user: UserProfile;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface RegisterRequest {
  email: string;
  password: string;
  firstName: string;
  lastName: string;
}

// ── System ──────────────────────────────────────────────────────────────────

/** GET /api/v1/system/health data */
export interface SystemHealth {
  application: string;
  status: string;
}

/** GET /actuator/health (Spring Boot). Components only when authorised. */
export interface ActuatorHealth {
  status: string;
  components?: Record<string, { status: string; details?: Record<string, unknown> }>;
}

// ── Market ──────────────────────────────────────────────────────────────────

export type InstrumentCategory = 'MAJOR' | 'MINOR' | 'EXOTIC' | 'METAL' | 'OTHER';

export interface InstrumentResponse {
  id: string;
  symbol: string;
  displayName: string;
  baseCurrency: string;
  quoteCurrency: string;
  category: InstrumentCategory;
  active: boolean;
  createdAt: IsoInstant;
}

export interface BrokerInstrumentResponse {
  id: string;
  instrumentId: string;
  canonicalSymbol: string;
  brokerName: string;
  brokerSymbol: string;
  pricePrecision: number;
  volumeMin: number | null;
  volumeMax: number | null;
  volumeStep: number | null;
  contractSize: number | null;
  active: boolean;
}

export interface MarketStatusResponse {
  pythonServiceAvailable: boolean;
  mt5Connected: boolean;
  mt5StatusMessage: string;
  availableInstruments: number;
  lastSyncedAt: IsoInstant | null;
  checkedAt: IsoInstant;
}

export interface CandleSourceResponse {
  brokerInstrumentId: string;
  brokerName: string;
  brokerSymbol: string;
  active: boolean;
  candleCount: number;
  latestCandleTime: IsoInstant;
}

export interface CandleResponse {
  id: string;
  symbol: string;
  timeframe: string;
  openTime: IsoInstant;
  open: number;
  high: number;
  low: number;
  close: number;
  tickVolume: number;
  realVolume: number | null;
  spread: number | null;
}

export interface BackfillJobResponse {
  id: string;
  brokerName: string;
  brokerSymbol: string;
  canonicalSymbol: string;
  timeframe: string;
  requestedFrom: IsoInstant;
  requestedTo: IsoInstant;
  batchSize: number;
  status: 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED' | string;
  startedAt: IsoInstant | null;
  completedAt: IsoInstant | null;
  cursorTime: IsoInstant | null;
  totalFetched: number;
  totalPersisted: number;
  batchesCompleted: number;
  errorMessage: string | null;
  createdAt: IsoInstant;
}

// ── Analysis ────────────────────────────────────────────────────────────────

export type TrendDirection = 'BULLISH' | 'BEARISH' | 'SIDEWAYS';
export type TrendStrength = 'STRONG' | 'MODERATE' | 'WEAK';
export type VolatilityRegime = 'HIGH' | 'MEDIUM' | 'LOW';

export interface AnalysisComputeResponse {
  symbol: string;
  timeframe: string;
  barsAnalysed: number;
  indicatorsPersisted: number;
  classificationsPersisted: number;
  swingPointsPersisted: number;
  srLevelsPersisted: number;
  structureEventsPersisted: number;
  fvgZonesPersisted: number;
  liquidityZonesPersisted: number;
  warnings: string[];
}

export interface MarketClassificationResponse {
  id: string;
  symbol: string;
  timeframe: string;
  candleTime: IsoInstant;
  trendDirection: TrendDirection | string;
  trendStrength: TrendStrength | string;
  volatilityRegime: VolatilityRegime | string;
  adxValue: number | null;
  atrValue: number | null;
  atrPercent: number | null;
}

/** Indicator names produced by python-services/app/services/analysis_service.py */
export type IndicatorName = 'EMA' | 'RSI' | 'ATR' | 'ADX' | 'DI_PLUS' | 'DI_MINUS';

export interface IndicatorResultResponse {
  id: string;
  symbol: string;
  timeframe: string;
  candleTime: IsoInstant;
  indicatorName: IndicatorName | string;
  indicatorPeriod: number;
  value: number;
}

export interface SwingPointResponse {
  id: string;
  symbol: string;
  timeframe: string;
  candleTime: IsoInstant;
  swingType: 'HIGH' | 'LOW' | string;
  price: number;
  lookback: number;
  confirmed: boolean;
}

export interface StructureEventResponse {
  id: string;
  symbol: string;
  timeframe: string;
  eventType: 'BOS' | 'CHOCH' | string;
  direction: 'BULLISH' | 'BEARISH' | string;
  levelPrice: number;
  pivotTime: IsoInstant;
  confirmationTime: IsoInstant;
  breakTime: IsoInstant;
  closePrice: number;
  description: string;
}

export interface LiquidityZoneResponse {
  id: string; symbol: string; timeframe: string;
  zoneType: 'EQUAL_HIGHS' | 'EQUAL_LOWS' | string;
  levelPrice: number; zoneLow: number; zoneHigh: number; tolerance: number;
  touchCount: number; firstSeenAt: IsoInstant; lastSeenAt: IsoInstant;
}

export interface FairValueGapResponse {
  id: string;
  symbol: string;
  timeframe: string;
  direction: 'BULLISH' | 'BEARISH' | string;
  lowerPrice: number;
  upperPrice: number;
  gapSize: number;
  firstCandleTime: IsoInstant;
  formationTime: IsoInstant;
  mitigationTime: IsoInstant | null;
  status: 'ACTIVE' | 'PARTIALLY_FILLED' | 'FILLED' | string;
}

export interface SupportResistanceLevelResponse {
  id: string;
  symbol: string;
  timeframe: string;
  levelType: 'SUPPORT' | 'RESISTANCE' | string;
  priceZoneLow: number;
  priceZoneHigh: number;
  touchCount: number;
  firstSeenAt: IsoInstant;
  lastSeenAt: IsoInstant;
  active: boolean;
}

// ── Python service (read-only) ──────────────────────────────────────────────

export interface PythonHealth {
  status: string;
  service: string;
}

/** python-services Mt5ConnectionStatus. account_login is deliberately never rendered. */
export interface PythonMt5Status {
  connected: boolean;
  message: string;
  server: string | null;
  account_login?: number | null;
}

/** python-services TickData. Decimals arrive as strings. */
export interface PythonTick {
  time: IsoInstant;
  bid: string | number;
  ask: string | number;
  last: string | number | null;
  spread_points: number | null;
}

/** python-services CandleData (GET /candles/{symbol}). open_time is broker wall-clock, "Z"-encoded. */
export interface PythonCandle {
  open_time: IsoInstant;
  open: string | number;
  high: string | number;
  low: string | number;
  close: string | number;
  tick_volume: number;
  real_volume: number | null;
  spread: number | null;
}

export const TIMEFRAMES = ['M1', 'M5', 'M15', 'M30', 'H1', 'H4', 'D1', 'W1', 'MN1'] as const;
export type Timeframe = (typeof TIMEFRAMES)[number];
