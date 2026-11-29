package com.araskos.ecommerce.stock;

import com.araskos.ecommerce.stock.dto.StockAdjustmentRequest;
import com.araskos.ecommerce.stock.dto.StockMovementResponse;
import com.araskos.ecommerce.stock.dto.StockResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/stock")
@RequiredArgsConstructor
public class StockController {

    private final StockService stockService;

    @GetMapping
    public List<StockResponse> getAll() {
        return stockService.getAll();
    }

    @GetMapping("/movements")
    public List<StockMovementResponse> getMovements(@RequestParam(required = false) Long productId) {
        return stockService.getMovements(productId);
    }

    @PostMapping("/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    public StockMovementResponse adjust(@Valid @RequestBody StockAdjustmentRequest request) {
        return stockService.adjust(request);
    }
}
