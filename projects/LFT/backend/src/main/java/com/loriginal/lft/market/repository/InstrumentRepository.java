package com.loriginal.lft.market.repository;

import com.loriginal.lft.market.entity.Instrument;
import com.loriginal.lft.market.entity.InstrumentCategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InstrumentRepository extends JpaRepository<Instrument, UUID> {

    Optional<Instrument> findBySymbol(String symbol);

    List<Instrument> findByActiveTrue();

    List<Instrument> findByCategoryAndActiveTrue(InstrumentCategory category);

    boolean existsBySymbol(String symbol);
}
