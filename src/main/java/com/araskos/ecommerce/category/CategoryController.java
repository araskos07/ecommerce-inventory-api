package com.araskos.ecommerce.category;

import com.araskos.ecommerce.category.dto.CategoryRequest;
import com.araskos.ecommerce.category.dto.CategoryResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Category")
@RestController
@PreAuthorize("hasAuthority('CATEGORIES_VIEW')")
@RequestMapping("/api/categories")
@RequiredArgsConstructor
public class CategoryController {

    private final CategoryService categoryService;

    @io.swagger.v3.oas.annotations.Operation(summary = "List categories")
    @GetMapping
    public List<CategoryResponse> getAll() {
        return categoryService.getAll();
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Get a category")
    @GetMapping("/{id}")
    public CategoryResponse getById(@PathVariable Long id) {
        return categoryService.getById(id);
    }

    @PreAuthorize("hasAuthority('CATEGORIES_MANAGE')")
    @io.swagger.v3.oas.annotations.Operation(summary = "Create a category")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CategoryResponse create(@Valid @RequestBody CategoryRequest request) {
        return categoryService.create(request);
    }

    @PreAuthorize("hasAuthority('CATEGORIES_MANAGE')")
    @io.swagger.v3.oas.annotations.Operation(summary = "Update a category")
    @PutMapping("/{id}")
    public CategoryResponse update(@PathVariable Long id, @Valid @RequestBody CategoryRequest request) {
        return categoryService.update(id, request);
    }

    @PreAuthorize("hasAuthority('CATEGORIES_MANAGE')")
    @io.swagger.v3.oas.annotations.Operation(summary = "Delete a category")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        categoryService.delete(id);
    }
}
