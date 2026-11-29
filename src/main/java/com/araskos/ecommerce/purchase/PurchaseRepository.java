package com.araskos.ecommerce.purchase;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PurchaseRepository extends JpaRepository<Purchase, Long> {

    @Query("select distinct p from Purchase p left join fetch p.items i left join fetch i.product where p.deletedAt is null order by p.purchaseDate desc, p.id desc")
    List<Purchase> findAllWithItems();

    @Query("select p from Purchase p left join fetch p.items i left join fetch i.product where p.id = :id and p.deletedAt is null")
    Optional<Purchase> findActiveWithItems(@Param("id") Long id);
}
