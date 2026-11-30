package com.araskos.ecommerce.product;

import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.common.Paging;
import com.araskos.ecommerce.file.ImageStorageService;
import com.araskos.ecommerce.product.dto.PriceHistoryResponse;
import com.araskos.ecommerce.product.dto.ProductRequest;
import com.araskos.ecommerce.product.dto.ProductResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@PreAuthorize("hasAuthority('PRODUCTS_VIEW')")
@RequestMapping("/api/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;
    private final ImageStorageService imageStorage;

    /** Paged search, e.g. /api/products?search=phone&categoryId=2&sort=price_desc&page=0&size=20 */
    @GetMapping
    public PageResponse<ProductResponse> search(@RequestParam(required = false) String search,
                                                @RequestParam(required = false) Long categoryId,
                                                @RequestParam(required = false) String sort,
                                                @RequestParam(required = false) Integer page,
                                                @RequestParam(required = false) Integer size) {
        return productService.search(search, categoryId,
                Paging.of(page, size, sort, ProductService.SORTABLE, Sort.by(Sort.Direction.DESC, "id")));
    }

    @GetMapping(value = "/export.csv", produces = "text/csv")
    public ResponseEntity<String> exportCsv() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"products.csv\"")
                .contentType(new MediaType("text", "csv"))
                .body(productService.exportCsv());
    }

    @GetMapping("/{id}")
    public ProductResponse getById(@PathVariable Long id) {
        return productService.getById(id);
    }

    @GetMapping("/{id}/prices")
    public List<PriceHistoryResponse> getPriceHistory(@PathVariable Long id) {
        return productService.getPriceHistory(id);
    }

    @PreAuthorize("hasAuthority('PRODUCTS_MANAGE')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProductResponse create(@Valid @RequestBody ProductRequest request) {
        return productService.create(request);
    }

    @PreAuthorize("hasAuthority('PRODUCTS_MANAGE')")
    @PutMapping("/{id}")
    public ProductResponse update(@PathVariable Long id, @Valid @RequestBody ProductRequest request) {
        return productService.update(id, request);
    }

    @PreAuthorize("hasAuthority('PRODUCTS_MANAGE')")
    @PostMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProductResponse uploadImage(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        String previous = productService.getById(id).imageUrl();
        String stored = imageStorage.storeProductImage(id, file);
        ProductResponse updated;
        try {
            updated = productService.setImage(id, stored);
        } catch (RuntimeException e) {
            // Not saved (e.g. the product changed at the same time): do not leave the new file behind
            imageStorage.delete(stored);
            throw e;
        }
        imageStorage.delete(previous);
        return updated;
    }

    @PreAuthorize("hasAuthority('PRODUCTS_MANAGE')")
    @DeleteMapping("/{id}/image")
    public ProductResponse removeImage(@PathVariable Long id) {
        String previous = productService.getById(id).imageUrl();
        ProductResponse updated = productService.setImage(id, null);
        imageStorage.delete(previous);
        return updated;
    }

    @PreAuthorize("hasAuthority('PRODUCTS_MANAGE')")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        productService.delete(id);
    }
}
