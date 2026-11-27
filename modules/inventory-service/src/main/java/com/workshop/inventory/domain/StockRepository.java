package com.workshop.inventory.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockRepository extends JpaRepository<Stock, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.productId = :productId")
    //Si la fila existe pero esta ocupada espera 3 segundos, puedes verlo en application.propertiesm en resources.
    //un poco escondido pero bueno. 
    Optional<Stock> findByIdForUpdate(@Param("productId") String productId);
}