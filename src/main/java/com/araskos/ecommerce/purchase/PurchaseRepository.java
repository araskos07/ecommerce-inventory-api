package com.araskos.ecommerce.purchase;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PurchaseRepository extends JpaRepository<Purchase, Long> {

    /** One page of purchases; the lines are loaded in batches when the page is turned into responses. */
    @Query(value = """
            select p from Purchase p
            where p.deletedAt is null and (:status is null or p.status = :status)
              and (cast(:since as LocalDate) is null or p.purchaseDate >= :since)
              and (:search = '' or p.supplierName ilike concat('%', :search, '%') escape '\\'
                               or p.invoiceNumber ilike concat('%', :search, '%') escape '\\')
            """,
            countQuery = """
            select count(p) from Purchase p
            where p.deletedAt is null and (:status is null or p.status = :status)
              and (cast(:since as LocalDate) is null or p.purchaseDate >= :since)
              and (:search = '' or p.supplierName ilike concat('%', :search, '%') escape '\\'
                               or p.invoiceNumber ilike concat('%', :search, '%') escape '\\')
            """)
    Page<Purchase> search(@Param("status") PurchaseStatus status, @Param("since") LocalDate since,
                          @Param("search") String search, Pageable pageable);

    /** Rows of [status, purchases, total amount] for the purchases dated on or after {@code since}. */
    @Query("""
            select p.status, count(p), sum(p.totalAmount) from Purchase p
            where p.deletedAt is null and p.purchaseDate >= :since
            group by p.status
            """)
    List<Object[]> totalsByStatus(@Param("since") LocalDate since);

    /** Rows of [supplier, purchases, total amount] of one status since a day, biggest amount first. */
    @Query("""
            select p.supplierName, count(p), sum(p.totalAmount) from Purchase p
            where p.deletedAt is null and p.purchaseDate >= :since and p.status = :status
            group by p.supplierName
            order by sum(p.totalAmount) desc, p.supplierName
            """)
    List<Object[]> topSuppliers(@Param("since") LocalDate since, @Param("status") PurchaseStatus status, Pageable pageable);

    @Query("select distinct p.supplierName from Purchase p where p.deletedAt is null order by p.supplierName")
    List<String> findSupplierNames(Pageable pageable);

    @Query("select p from Purchase p left join fetch p.items i left join fetch i.product where p.id = :id and p.deletedAt is null")
    Optional<Purchase> findActiveWithItems(@Param("id") Long id);

    /** Total of the purchases one person booked from one supplier since a moment, received or waiting. */
    @Query("""
            select coalesce(sum(p.totalAmount), 0) from Purchase p
            where p.createdById = :userId and p.supplierKey = :supplierKey and p.createdAt >= :since
              and p.deletedAt is null and p.status <> com.araskos.ecommerce.purchase.PurchaseStatus.REJECTED
            """)
    java.math.BigDecimal totalSince(@Param("userId") Long userId, @Param("supplierKey") String supplierKey,
                                    @Param("since") java.time.LocalDateTime since);

    /** Rows of [product id, units] of the same purchases as {@link #totalSince}. */
    @Query("""
            select i.product.id, sum(i.quantity) from PurchaseItem i join i.purchase p
            where p.createdById = :userId and p.supplierKey = :supplierKey and p.createdAt >= :since
              and p.deletedAt is null and p.status <> com.araskos.ecommerce.purchase.PurchaseStatus.REJECTED
            group by i.product.id
            """)
    List<Object[]> unitsSince(@Param("userId") Long userId, @Param("supplierKey") String supplierKey,
                              @Param("since") java.time.LocalDateTime since);
}
