package com.loriginal.lft.market.repository;

import com.loriginal.lft.market.entity.MarketDataSync;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MarketDataSyncRepository extends JpaRepository<MarketDataSync, UUID> {

    Optional<MarketDataSync> findByBrokerInstrumentIdAndTimeframe(
            UUID brokerInstrumentId, String timeframe);

    List<MarketDataSync> findAllByOrderByLastSyncedAtDesc();
}
