package com.araskos.ecommerce.order;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    @Query("""
            select distinct o from Order o
            join fetch o.customer
            left join fetch o.shippingAddress
            left join fetch o.items i left join fetch i.product
            where o.deletedAt is null and (:status is null or o.status = :status)
            order by o.createdAt desc
            """)
    List<Order> findAllWithDetails(@Param("status") OrderStatus status);

    @Query("""
            select o from Order o
            join fetch o.customer
            left join fetch o.shippingAddress
            left join fetch o.items i left join fetch i.product
            where o.id = :id and o.deletedAt is null
            """)
    Optional<Order> findActiveWithDetails(@Param("id") Long id);

    @Query("select o from Order o where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :since")
    List<Order> findSince(@Param("since") LocalDateTime since, @Param("excluded") OrderStatus excluded);

    @Query(value = """
            select o from Order o join o.customer c
            where o.deletedAt is null and (:status is null or o.status = :status)
              and (:customerId is null or c.id = :customerId)
              and (:search = '' or lower(o.orderNumber) like concat('%', :search, '%')
                   or lower(concat(c.firstName, ' ', c.lastName)) like concat('%', :search, '%')
                   or lower(c.email) like concat('%', :search, '%'))
            """,
            countQuery = """
            select count(o) from Order o join o.customer c
            where o.deletedAt is null and (:status is null or o.status = :status)
              and (:customerId is null or c.id = :customerId)
              and (:search = '' or lower(o.orderNumber) like concat('%', :search, '%')
                   or lower(concat(c.firstName, ' ', c.lastName)) like concat('%', :search, '%')
                   or lower(c.email) like concat('%', :search, '%'))
            """)
    Page<Order> search(@Param("status") OrderStatus status, @Param("customerId") Long customerId,
                       @Param("search") String search, Pageable pageable);

    @Query("""
            select distinct o from Order o
            left join fetch o.items i left join fetch i.product
            where o.customer.id = :customerId and o.deletedAt is null
            order by o.createdAt desc
            """)
    List<Order> findAllForCustomer(@Param("customerId") Long customerId);

    @Query("""
            select o from Order o join fetch o.customer
            left join fetch o.items i left join fetch i.product p left join fetch p.category
            where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :from and o.createdAt < :to
            order by o.createdAt
            """)
    List<Order> findForReport(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                              @Param("excluded") OrderStatus excluded);

    long countByDeletedAtIsNull();

    /** One row per customer: how many orders, what they spent (cancelled orders excluded) and when they last ordered. */
    @Query("""
            select o.customer.id as customerId, count(o) as orders,
                   sum(case when o.status <> :excluded then o.totalAmount else null end) as spent,
                   sum(case when o.status <> :excluded then 1 else 0 end) as countedOrders,
                   max(o.createdAt) as lastOrderAt
            from Order o
            where o.deletedAt is null
            group by o.customer.id
            """)
    List<CustomerOrderStats> customerStats(@Param("excluded") OrderStatus excluded);

    interface CustomerOrderStats {
        Long getCustomerId();
        Long getOrders();
        java.math.BigDecimal getSpent();
        Long getCountedOrders();
        LocalDateTime getLastOrderAt();
    }
}
