package com.araskos.ecommerce.product;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProductRepository extends JpaRepository<Product, Long> {

    @Query(value = """
            select p from Product p left join p.category c
            where p.deletedAt is null
              and (:categoryId is null or c.id = :categoryId or c.parent.id = :categoryId)
              and (:search = '' or p.name ilike concat('%', :search, '%') escape '\\'
                               or p.sku ilike concat('%', :search, '%') escape '\\')
            """,
            countQuery = """
            select count(p) from Product p left join p.category c
            where p.deletedAt is null
              and (:categoryId is null or c.id = :categoryId or c.parent.id = :categoryId)
              and (:search = '' or p.name ilike concat('%', :search, '%') escape '\\'
                               or p.sku ilike concat('%', :search, '%') escape '\\')
            """)
    Page<Product> search(@Param("search") String search, @Param("categoryId") Long categoryId, Pageable pageable);

    @Query("select p from Product p left join fetch p.category where p.deletedAt is null order by p.name")
    List<Product> findAllActive();

    Optional<Product> findByIdAndDeletedAtIsNull(Long id);

    boolean existsBySkuIgnoreCaseAndDeletedAtIsNull(String sku);

    boolean existsByCategoryIdAndDeletedAtIsNull(Long categoryId);

    long countByDeletedAtIsNull();

    /** Number of active products per category id: rows of [categoryId, count]. */
    @Query("select p.category.id, count(p) from Product p where p.deletedAt is null and p.category is not null group by p.category.id")
    List<Object[]> countPerCategory();
}
