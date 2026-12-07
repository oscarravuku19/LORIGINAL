package com.loriginal.lft.risk.api;

/**
 * The single live entry point for risk approval (shared contract). Implementations gather the live
 * {@link RiskContext} from the broker and the kill switch, then delegate to {@link RiskEngine}. Any failure to
 * obtain state yields a REJECTED decision (fail closed), never an exception that could be mistaken for approval.
 */
public interface RiskGateway {

    RiskDecision evaluate(TradeIntent intent);
}
