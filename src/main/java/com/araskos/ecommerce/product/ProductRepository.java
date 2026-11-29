package com.araskos.ecommerce.product;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProductRepository extends JpaRepository<Product, Long> {

    @Query("""
            select p from Product p left join fetch p.category
            where p.deletedAt is null
              and (:categoryId is null or p.category.id = :categoryId)
              and (:search = '' or lower(p.name) like concat('%', :search, '%')
                               or lower(p.sku) like concat('%', :search, '%'))
            order by p.id desc
            """)
    List<Product> search(@Param("search") String search, @Param("categoryId") Long categoryId);

    Optional<Product> findByIdAndDeletedAtIsNull(Long id);

    boolean existsBySkuIgnoreCaseAndDeletedAtIsNull(String sku);

    boolean existsByCategoryIdAndDeletedAtIsNull(Long categoryId);

    long countByDeletedAtIsNull();
}
