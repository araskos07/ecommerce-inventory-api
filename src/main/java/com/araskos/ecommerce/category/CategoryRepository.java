package com.araskos.ecommerce.category;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CategoryRepository extends JpaRepository<Category, Long> {

    // Spring writes the SQL from the method name; "DeletedAtIsNull" hides soft-deleted rows
    List<Category> findAllByDeletedAtIsNullOrderByNameAsc();

    Optional<Category> findByIdAndDeletedAtIsNull(Long id);

    Optional<Category> findByNameIgnoreCaseAndDeletedAtIsNull(String name);

    boolean existsByNameIgnoreCaseAndDeletedAtIsNull(String name);

    boolean existsByParentIdAndDeletedAtIsNull(Long parentId);
}
