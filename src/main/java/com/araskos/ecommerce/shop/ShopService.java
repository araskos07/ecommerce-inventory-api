package com.araskos.ecommerce.shop;

import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.product.Product;
import com.araskos.ecommerce.product.ProductRepository;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.shop.dto.ShopProduct;
import com.araskos.ecommerce.stock.Stock;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ShopService {

    private final ProductRepository productRepository;
    private final ProductService productService;

    @Transactional(readOnly = true)
    public PageResponse<ShopProduct> search(String search, Long categoryId, Pageable pageable) {
        String term = search == null ? "" : search.trim().toLowerCase();
        Page<Product> page = productRepository.search(term, categoryId, pageable);
        Map<Long, Stock> stocks = productService.stocksOf(page.getContent());
        return PageResponse.of(page, p -> ShopProduct.from(p, stocks.get(p.getId())));
    }

    @Transactional(readOnly = true)
    public ShopProduct getProduct(Long id) {
        Product product = productService.findActive(id);
        return ShopProduct.from(product, productService.stocksOf(List.of(product)).get(id));
    }
}
