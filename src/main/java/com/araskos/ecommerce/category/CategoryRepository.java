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

    /** Locks every active category until the transaction ends, so changes to the tree run one at a time. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select c from Category c where c.deletedAt is null order by c.id")
    List<Category> lockAllActive();

    /** The parent's id read straight from the database, never from an older copy in memory. */
    @org.springframework.data.jpa.repository.Query("select c.parent.id from Category c where c.id = :id")
    Long findParentId(@org.springframework.data.repository.query.Param("id") Long id);
}
