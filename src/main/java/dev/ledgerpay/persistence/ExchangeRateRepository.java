package dev.ledgerpay.persistence;

import dev.ledgerpay.domain.ExchangeRate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExchangeRateRepository extends JpaRepository<ExchangeRate, ExchangeRate.Pair> {

    @Query("select r from ExchangeRate r where r.pair.base = :base and r.pair.quote = :quote")
    Optional<ExchangeRate> find(@Param("base") String base, @Param("quote") String quote);

    @Query("select r from ExchangeRate r order by r.pair.base, r.pair.quote")
    List<ExchangeRate> findAllOrdered();
}
