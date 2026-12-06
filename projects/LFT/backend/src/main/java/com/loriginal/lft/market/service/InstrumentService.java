package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.PythonInstrumentDto;
import com.loriginal.lft.market.dto.SyncResult;
import com.loriginal.lft.market.entity.BrokerInstrument;
import com.loriginal.lft.market.entity.Instrument;
import com.loriginal.lft.market.repository.BrokerInstrumentRepository;
import com.loriginal.lft.market.repository.InstrumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class InstrumentService {

    private static final Logger log = LoggerFactory.getLogger(InstrumentService.class);

    private final InstrumentRepository instrumentRepository;
    private final BrokerInstrumentRepository brokerInstrumentRepository;
    private final MarketDataClient marketDataClient;

    public InstrumentService(
            InstrumentRepository instrumentRepository,
            BrokerInstrumentRepository brokerInstrumentRepository,
            MarketDataClient marketDataClient
    ) {
        this.instrumentRepository = instrumentRepository;
        this.brokerInstrumentRepository = brokerInstrumentRepository;
        this.marketDataClient = marketDataClient;
    }

    // ── Queries ───────────────────────────────────────────────────────────────

    public List<Instrument> findAllActive() {
        return instrumentRepository.findByActiveTrue();
    }

    public Optional<Instrument> findBySymbol(String symbol) {
        return instrumentRepository.findBySymbol(symbol.toUpperCase());
    }

    public List<BrokerInstrument> findBrokerMappings(String symbol) {
        return instrumentRepository.findBySymbol(symbol.toUpperCase())
                .map(i -> brokerInstrumentRepository.findByInstrumentIdAndActiveTrue(i.getId()))
                .orElse(List.of());
    }

    // ── Sync ──────────────────────────────────────────────────────────────────

    /**
     * Discover broker symbols from the Python service and upsert broker instrument
     * mappings. Only symbols that match a known canonical instrument are linked;
     * unrecognised symbols are skipped and logged at DEBUG.
     *
     * <p>Loads all canonical symbols once to avoid N+1 queries during resolution.</p>
     */
    @Transactional
    public SyncResult syncFromBroker(String brokerName) {
        List<PythonInstrumentDto> discovered = marketDataClient.getInstruments();

        if (discovered.isEmpty()) {
            log.warn("No instruments returned from Python service for broker '{}'", brokerName);
            return new SyncResult(0, 0, 0,
                    "Python service returned no instruments. Check MT5 connection.");
        }

        // Load all canonical instruments once — avoids one SELECT per broker symbol
        Map<String, Instrument> canonicalBySymbol = instrumentRepository.findAll()
                .stream()
                .collect(Collectors.toMap(Instrument::getSymbol, Function.identity()));

        Set<String> canonicalSymbols = canonicalBySymbol.keySet();

        int created = 0;
        int updated = 0;
        int skipped = 0;

        for (PythonInstrumentDto dto : discovered) {
            String brokerSymbol = dto.symbol();
            if (brokerSymbol == null || brokerSymbol.isBlank()) continue;

            String canonical = resolveCanonical(brokerSymbol.toUpperCase(), canonicalSymbols);
            Instrument instrument = canonicalBySymbol.get(canonical);

            if (instrument == null) {
                skipped++;
                log.debug("No canonical match for broker symbol '{}' (tried '{}')",
                        brokerSymbol, canonical);
                continue;
            }

            Optional<BrokerInstrument> existing =
                    brokerInstrumentRepository.findByBrokerNameAndBrokerSymbol(brokerName, brokerSymbol);

            if (existing.isPresent()) {
                BrokerInstrument bi = existing.get();
                applyMetadata(bi, dto);
                brokerInstrumentRepository.save(bi);
                updated++;
            } else {
                BrokerInstrument bi = new BrokerInstrument();
                bi.setId(UUID.randomUUID());
                bi.setInstrument(instrument);
                bi.setBrokerName(brokerName);
                bi.setBrokerSymbol(brokerSymbol);
                applyMetadata(bi, dto);
                bi.setActive(true);
                bi.setCreatedAt(Instant.now());
                bi.setUpdatedAt(Instant.now());
                brokerInstrumentRepository.save(bi);
                created++;
            }
        }

        log.info("Instrument sync for broker '{}': {} discovered, {} created, {} updated, {} skipped (no canonical match)",
                brokerName, discovered.size(), created, updated, skipped);

        return new SyncResult(discovered.size(), created, updated,
                "Sync completed for broker '" + brokerName + "': "
                        + created + " created, " + updated + " updated, " + skipped + " skipped.");
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    /**
     * Map a broker symbol to a canonical symbol using the known symbol set.
     * First tries an exact match, then strips common broker suffixes.
     *
     * <p>This is a heuristic. Human review of unmatched symbols is recommended.</p>
     * <p>Examples: {@code EURUSD.a → EURUSD}, {@code EURUSDm → EURUSD}.</p>
     */
    private static String resolveCanonical(String upperBrokerSymbol, Set<String> knownSymbols) {
        if (knownSymbols.contains(upperBrokerSymbol)) return upperBrokerSymbol;

        // Strip dot and everything after (e.g. EURUSD.a → EURUSD)
        String stripped = upperBrokerSymbol.replaceAll("\\..*$", "");
        if (knownSymbols.contains(stripped)) return stripped;

        // Strip common single-char/word suffixes (e.g. EURUSDm → EURUSD)
        String withoutSuffix = stripped.replaceAll("(M|PRO|ECN|STP|RAW|MICRO|MINI|[A-C])$", "");
        if (knownSymbols.contains(withoutSuffix)) return withoutSuffix;

        return upperBrokerSymbol; // return as-is; will produce no match
    }

    private static void applyMetadata(BrokerInstrument bi, PythonInstrumentDto dto) {
        if (dto.digits() > 0)           bi.setPricePrecision(dto.digits());
        if (dto.volumeMin()  != null)   bi.setVolumeMin(dto.volumeMin());
        if (dto.volumeMax()  != null)   bi.setVolumeMax(dto.volumeMax());
        if (dto.volumeStep() != null)   bi.setVolumeStep(dto.volumeStep());
        if (dto.contractSize() != null) bi.setContractSize(dto.contractSize());
    }
}
