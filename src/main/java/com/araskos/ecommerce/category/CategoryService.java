package com.araskos.ecommerce.category;

import com.araskos.ecommerce.category.dto.CategoryRequest;
import com.araskos.ecommerce.category.dto.CategoryResponse;
import com.araskos.ecommerce.common.DuplicateResourceException;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.product.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CategoryService {

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final com.araskos.ecommerce.audit.AuditService auditService;

    @Transactional(readOnly = true)
    public List<CategoryResponse> getAll() {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : productRepository.countPerCategory()) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        return categoryRepository.findAllByDeletedAtIsNullOrderByNameAsc().stream()
                .map(c -> CategoryResponse.from(c, counts.getOrDefault(c.getId(), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public CategoryResponse getById(Long id) {
        return CategoryResponse.from(findActive(id));
    }

    @Transactional
    public CategoryResponse create(CategoryRequest request) {
        if (categoryRepository.existsByNameIgnoreCaseAndDeletedAtIsNull(request.name())) {
            throw new DuplicateResourceException("Category already exists: " + request.name());
        }
        Category category = new Category();
        applyRequest(category, request);
        categoryRepository.save(category);
        auditService.record("category.create", "Category", category.getId(), "Added category " + category.getName());
        return CategoryResponse.from(category);
    }

    @Transactional
    public CategoryResponse update(Long id, CategoryRequest request) {
        if (request.parentId() != null) {
            // Two categories moved under each other at the same moment could otherwise both pass the loop check
            categoryRepository.lockAllActive();
        }
        Category category = findActive(id);
        boolean nameChanged = !category.getName().equalsIgnoreCase(request.name());
        if (nameChanged && categoryRepository.existsByNameIgnoreCaseAndDeletedAtIsNull(request.name())) {
            throw new DuplicateResourceException("Category already exists: " + request.name());
        }
        if (id.equals(request.parentId())) {
            throw new IllegalArgumentException("A category cannot be its own parent");
        }
        ensureNotUnderItself(id, request.parentId());
        applyRequest(category, request);
        auditService.record("category.update", "Category", id, "Updated category " + category.getName());
        return CategoryResponse.from(category);
    }

    @Transactional
    public void delete(Long id) {
        Category category = findActive(id);
        if (categoryRepository.existsByParentIdAndDeletedAtIsNull(id)) {
            throw new BusinessException("Delete the sub-categories first");
        }
        if (productRepository.existsByCategoryIdAndDeletedAtIsNull(id)) {
            throw new BusinessException("This category still has products. Move or delete them first");
        }
        category.markDeleted(); // soft delete: no DELETE query, only deleted_datetime is set
        auditService.record("category.delete", "Category", id, "Removed category " + category.getName());
    }

    /** Walks up from the new parent: if it reaches the category itself, the move would create a loop. */
    private void ensureNotUnderItself(Long id, Long parentId) {
        java.util.Set<Long> seen = new java.util.HashSet<>();
        Long current = parentId;
        while (current != null && seen.add(current)) {
            if (current.equals(id)) {
                throw new IllegalArgumentException("A category cannot be moved under one of its own sub-categories");
            }
            current = categoryRepository.findParentId(current);
        }
    }

    private Category findActive(Long id) {
        return categoryRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found: " + id));
    }

    private void applyRequest(Category category, CategoryRequest request) {
        category.setName(request.name().trim());
        category.setDescription(request.description());
        category.setParent(request.parentId() != null ? findActive(request.parentId()) : null);
    }
}
