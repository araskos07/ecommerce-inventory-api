package com.araskos.ecommerce.stock;

import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.product.Product;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StockServiceTest {

    @Mock
    private StockRepository stockRepository;

    @Mock
    private StockMovementRepository movementRepository;

    @InjectMocks
    private StockService stockService;

    private Product product;
    private Stock stock;

    @BeforeEach
    void setUp() {
        product = new Product();
        product.setId(1L);
        product.setName("Espresso Machine");
        product.setCurrentPrice(new BigDecimal("429.00"));

        stock = new Stock(product, 3);
        stock.setQuantity(10);
        lenient().when(stockRepository.findByProductId(1L)).thenReturn(Optional.of(stock));
    }

    @Test
    void decreaseRemovesStockAndLogsTheMovement() {
        when(movementRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        stockService.decrease(product, 4, MovementType.SALE, "ORD-000001");

        assertThat(stock.getQuantity()).isEqualTo(6);
        ArgumentCaptor<StockMovement> captor = ArgumentCaptor.forClass(StockMovement.class);
        verify(movementRepository).save(captor.capture());
        assertThat(captor.getValue().getQuantityChange()).isEqualTo(-4);
        assertThat(captor.getValue().getQuantityAfter()).isEqualTo(6);
        assertThat(captor.getValue().getReference()).isEqualTo("ORD-000001");
    }

    @Test
    void decreaseRejectsSellingMoreThanAvailable() {
        assertThatThrownBy(() -> stockService.decrease(product, 11, MovementType.SALE, "ORD-000002"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("available 10");

        assertThat(stock.getQuantity()).isEqualTo(10);
        verify(movementRepository, never()).save(any());
    }

    @Test
    void increaseAddsStock() {
        when(movementRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        stockService.increase(product, 5, MovementType.PURCHASE, "Purchase #1");

        assertThat(stock.getQuantity()).isEqualTo(15);
        assertThat(stock.isLow()).isFalse();
    }

    @Test
    void zeroOrNegativeQuantitiesAreRejected() {
        assertThatThrownBy(() -> stockService.increase(product, 0, MovementType.PURCHASE, "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> stockService.decrease(product, -2, MovementType.SALE, "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
