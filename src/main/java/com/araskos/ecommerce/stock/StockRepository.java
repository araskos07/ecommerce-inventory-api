package com.araskos.ecommerce.stock;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface StockRepository extends JpaRepository<Stock, Long> {

    Optional<Stock> findByProductId(Long productId);

    List<Stock> findAllByProductIdIn(Collection<Long> productIds);

    @Query("select s from Stock s join fetch s.product p left join fetch p.category where p.deletedAt is null order by s.quantity asc")
    List<Stock> findAllActiveWithProduct();
}
