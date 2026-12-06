package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.MarketStatusResponse;
import com.loriginal.lft.market.dto.PythonMt5StatusDto;
import com.loriginal.lft.market.repository.InstrumentRepository;
import com.loriginal.lft.market.repository.MarketDataSyncRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;

@Service
public class MarketStatusService {

    private final MarketDataClient marketDataClient;
    private final InstrumentRepository instrumentRepository;
    private final MarketDataSyncRepository syncRepository;

    public MarketStatusService(
            MarketDataClient marketDataClient,
            InstrumentRepository instrumentRepository,
            MarketDataSyncRepository syncRepository
    ) {
        this.marketDataClient = marketDataClient;
        this.instrumentRepository = instrumentRepository;
        this.syncRepository = syncRepository;
    }

    public MarketStatusResponse getStatus() {
        boolean pythonAvailable = marketDataClient.isHealthy();

        boolean mt5Connected = false;
        String mt5Message = "Python service unavailable";

        if (pythonAvailable) {
            Optional<PythonMt5StatusDto> status = marketDataClient.getMt5Status();
            if (status.isPresent()) {
                mt5Connected = status.get().connected();
                mt5Message = status.get().message();
            } else {
                mt5Message = "MT5 status unavailable";
            }
        }

        int instruments = (int) instrumentRepository.count();

        Instant lastSync = syncRepository.findAllByOrderByLastSyncedAtDesc()
                .stream()
                .findFirst()
                .map(s -> s.getLastSyncedAt())
                .orElse(null);

        return new MarketStatusResponse(
                pythonAvailable, mt5Connected, mt5Message,
                instruments, lastSync, Instant.now());
    }
}
