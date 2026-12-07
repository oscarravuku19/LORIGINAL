package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.time.BrokerTimeConverter.BrokerTimestamp;

/** A Python candle together with its raw broker time converted to UTC (S4). */
public record BrokerBar(PythonCandleDto dto, BrokerTimestamp time) {
}
