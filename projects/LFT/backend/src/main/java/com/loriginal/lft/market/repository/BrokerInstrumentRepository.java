package com.loriginal.lft.market.repository;

import com.loriginal.lft.market.entity.BrokerInstrument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BrokerInstrumentRepository extends JpaRepository<BrokerInstrument, UUID> {

    Optional<BrokerInstrument> findByBrokerNameAndBrokerSymbol(String brokerName, String brokerSymbol);

    List<BrokerInstrument> findByBrokerNameAndActiveTrue(String brokerName);

    @EntityGraph(attributePaths = "instrument")
    List<BrokerInstrument> findByInstrumentIdAndActiveTrue(UUID instrumentId);

    boolean existsByBrokerNameAndBrokerSymbol(String brokerName, String brokerSymbol);
}
