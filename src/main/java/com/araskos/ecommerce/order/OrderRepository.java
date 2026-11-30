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

    /** Ids of the newest active orders; the page decides how many. */
    @Query("select o.id from Order o where o.deletedAt is null order by o.createdAt desc, o.id desc")
    List<Long> findNewestIds(Pageable pageable);

    @Query("""
            select distinct o from Order o
            join fetch o.customer
            left join fetch o.shippingAddress
            left join fetch o.items i left join fetch i.product
            where o.id in :ids
            """)
    List<Order> findAllWithDetailsByIdIn(@Param("ids") java.util.Collection<Long> ids);

    /**
     * Revenue and order count of the orders placed since {@code since}, split at {@code cutoff}: the
     * recent part is [cutoff, now], the earlier part [since, cutoff). Excluded status and removed orders do not count.
     */
    @Query("""
            select sum(case when o.createdAt >= :cutoff then o.totalAmount else null end) as recentRevenue,
                   sum(case when o.createdAt >= :cutoff then 1 else 0 end) as recentOrders,
                   sum(case when o.createdAt < :cutoff then o.totalAmount else null end) as earlierRevenue,
                   sum(case when o.createdAt < :cutoff then 1 else 0 end) as earlierOrders
            from Order o
            where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :since
            """)
    WindowTotals windowTotals(@Param("since") LocalDateTime since, @Param("cutoff") LocalDateTime cutoff,
                              @Param("excluded") OrderStatus excluded);

    interface WindowTotals {
        java.math.BigDecimal getRecentRevenue();
        Long getRecentOrders();
        java.math.BigDecimal getEarlierRevenue();
        Long getEarlierOrders();
    }

    /** Revenue and order count per calendar day since {@code since}. Days without orders have no row. */
    @Query("""
            select cast(o.createdAt as LocalDate) as day, sum(o.totalAmount) as total, count(o) as orders
            from Order o
            where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :since
            group by cast(o.createdAt as LocalDate)
            """)
    List<DayTotal> dailyTotals(@Param("since") LocalDateTime since, @Param("excluded") OrderStatus excluded);

    interface DayTotal {
        java.time.LocalDate getDay();
        java.math.BigDecimal getTotal();
        Long getOrders();
    }

    /** Units and revenue per product over the orders placed since {@code since}, best sellers by revenue first. */
    @Query("""
            select p.id as productId, p.name as name, sum(i.quantity) as quantity, sum(i.lineTotal) as revenue
            from OrderItem i join i.order o join i.product p
            where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :since
            group by p.id, p.name
            order by sum(i.lineTotal) desc, p.id
            """)
    List<ProductTotal> productTotals(@Param("since") LocalDateTime since, @Param("excluded") OrderStatus excluded,
                                     Pageable pageable);

    interface ProductTotal {
        Long getProductId();
        String getName();
        Long getQuantity();
        java.math.BigDecimal getRevenue();
    }

    @Query(value = """
            select o from Order o join o.customer c
            where o.deletedAt is null and (:status is null or o.status = :status)
              and (:customerId is null or c.id = :customerId)
              and (:search = '' or o.orderNumber ilike concat('%', :search, '%') escape '\\'
                   or concat(c.firstName, ' ', c.lastName) ilike concat('%', :search, '%') escape '\\'
                   or c.email ilike concat('%', :search, '%') escape '\\')
            """,
            countQuery = """
            select count(o) from Order o join o.customer c
            where o.deletedAt is null and (:status is null or o.status = :status)
              and (:customerId is null or c.id = :customerId)
              and (:search = '' or o.orderNumber ilike concat('%', :search, '%') escape '\\'
                   or concat(c.firstName, ' ', c.lastName) ilike concat('%', :search, '%') escape '\\'
                   or c.email ilike concat('%', :search, '%') escape '\\')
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

    // ---- Sales report: every figure is summed by the database over [from, to) ----------------------------

    @Query("""
            select sum(o.totalAmount), count(o) from Order o
            where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :from and o.createdAt < :to
            """)
    List<Object[]> reportTotals(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                @Param("excluded") OrderStatus excluded);

    @Query("""
            select count(o) from Order o
            where o.deletedAt is null and o.status = :status and o.createdAt >= :from and o.createdAt < :to
            """)
    long countByStatusBetween(@Param("status") OrderStatus status, @Param("from") LocalDateTime from,
                              @Param("to") LocalDateTime to);

    /** Rows of [category name or null, revenue, units]. */
    @Query("""
            select c.name, sum(i.lineTotal), sum(i.quantity)
            from OrderItem i join i.order o join i.product p left join p.category c
            where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :from and o.createdAt < :to
            group by c.name
            """)
    List<Object[]> reportByCategory(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                    @Param("excluded") OrderStatus excluded);

    /** Rows of [year, month, revenue]. */
    @Query("""
            select year(o.createdAt), month(o.createdAt), sum(o.totalAmount)
            from Order o
            where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :from and o.createdAt < :to
            group by year(o.createdAt), month(o.createdAt)
            """)
    List<Object[]> reportRevenueByMonth(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                        @Param("excluded") OrderStatus excluded);

    /** Rows of [year, month, units]. */
    @Query("""
            select year(o.createdAt), month(o.createdAt), sum(i.quantity)
            from OrderItem i join i.order o
            where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :from and o.createdAt < :to
            group by year(o.createdAt), month(o.createdAt)
            """)
    List<Object[]> reportUnitsByMonth(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                      @Param("excluded") OrderStatus excluded);

    /** Rows of [customer id, first name, last name, email, orders, revenue], biggest spenders first. */
    @Query("""
            select c.id, c.firstName, c.lastName, c.email, count(o), sum(o.totalAmount)
            from Order o join o.customer c
            where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :from and o.createdAt < :to
            group by c.id, c.firstName, c.lastName, c.email
            order by sum(o.totalAmount) desc, c.id
            """)
    List<Object[]> reportTopCustomers(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                      @Param("excluded") OrderStatus excluded, Pageable pageable);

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

    /** Active customers with at least one order. */
    @Query("""
            select count(distinct c.id) from Order o join o.customer c
            where o.deletedAt is null and c.deletedAt is null and c.role = com.araskos.ecommerce.user.Role.CUSTOMER
            """)
    long countCustomersWithOrders();

    /** The biggest spenders among active customers (cancelled orders do not count towards spent). */
    @Query("""
            select c.id as customerId, c.firstName as firstName, c.lastName as lastName, count(o) as orders,
                   sum(case when o.status <> :excluded then o.totalAmount else null end) as spent,
                   sum(case when o.status <> :excluded then 1 else 0 end) as countedOrders,
                   max(o.createdAt) as lastOrderAt
            from Order o join o.customer c
            where o.deletedAt is null and c.deletedAt is null and c.role = com.araskos.ecommerce.user.Role.CUSTOMER
            group by c.id, c.firstName, c.lastName
            order by coalesce(sum(case when o.status <> :excluded then o.totalAmount else null end), 0) desc, c.id
            """)
    List<NamedCustomerStats> topCustomersBySpent(@Param("excluded") OrderStatus excluded, Pageable pageable);

    /** Active customers with the most orders that count (not cancelled). */
    @Query("""
            select c.id as customerId, c.firstName as firstName, c.lastName as lastName, count(o) as orders,
                   sum(case when o.status <> :excluded then o.totalAmount else null end) as spent,
                   sum(case when o.status <> :excluded then 1 else 0 end) as countedOrders,
                   max(o.createdAt) as lastOrderAt
            from Order o join o.customer c
            where o.deletedAt is null and c.deletedAt is null and c.role = com.araskos.ecommerce.user.Role.CUSTOMER
            group by c.id, c.firstName, c.lastName
            order by sum(case when o.status <> :excluded then 1 else 0 end) desc, c.id
            """)
    List<NamedCustomerStats> topCustomersByOrders(@Param("excluded") OrderStatus excluded, Pageable pageable);

    /** Active customers who ordered most recently. */
    @Query("""
            select c.id as customerId, c.firstName as firstName, c.lastName as lastName, count(o) as orders,
                   sum(case when o.status <> :excluded then o.totalAmount else null end) as spent,
                   sum(case when o.status <> :excluded then 1 else 0 end) as countedOrders,
                   max(o.createdAt) as lastOrderAt
            from Order o join o.customer c
            where o.deletedAt is null and c.deletedAt is null and c.role = com.araskos.ecommerce.user.Role.CUSTOMER
            group by c.id, c.firstName, c.lastName
            order by max(o.createdAt) desc, c.id
            """)
    List<NamedCustomerStats> topCustomersByRecent(@Param("excluded") OrderStatus excluded, Pageable pageable);

    interface NamedCustomerStats extends CustomerOrderStats {
        String getFirstName();
        String getLastName();
    }

    interface CustomerOrderStats {
        Long getCustomerId();
        Long getOrders();
        java.math.BigDecimal getSpent();
        Long getCountedOrders();
        LocalDateTime getLastOrderAt();
    }
}
