package com.loriginal.lft.market.dto;

import com.loriginal.lft.market.entity.BrokerInstrument;

import java.math.BigDecimal;
import java.util.UUID;

public record BrokerInstrumentResponse(
        UUID id,
        UUID instrumentId,
        String canonicalSymbol,
        String brokerName,
        String brokerSymbol,
        int pricePrecision,
        BigDecimal volumeMin,
        BigDecimal volumeMax,
        BigDecimal volumeStep,
        BigDecimal contractSize,
        boolean active
) {
    public static BrokerInstrumentResponse from(BrokerInstrument b) {
        return new BrokerInstrumentResponse(
                b.getId(),
                b.getInstrument().getId(),
                b.getInstrument().getSymbol(),
                b.getBrokerName(),
                b.getBrokerSymbol(),
                b.getPricePrecision(),
                b.getVolumeMin(), b.getVolumeMax(), b.getVolumeStep(),
                b.getContractSize(), b.isActive());
    }
}
