package com.ecommerce.ordermanagement;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "orders", uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "claimed_cart_revision"}))
class OrderEntity implements Persistable<UUID> {
    @Id
    @Column(name = "id")
    private UUID id;
    @Column(name = "user_id", nullable = false)
    private UUID userId;
    @Column(name = "cart_revision", nullable = false)
    private UUID cartRevision;
    @Column(name = "claimed_cart_revision")
    private UUID claimedCartRevision;
    @Column(nullable = false, precision = 20, scale = 2)
    private BigDecimal total;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 24)
    private Status status;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "payment_mode", nullable = false, length = 8)
    private PaymentMode paymentMode;
    @ElementCollection
    @CollectionTable(name = "order_items", joinColumns = @JoinColumn(name = "order_id"))
    @MapKeyColumn(name = "product_id")
    private Map<UUID, OrderItem> items = new HashMap<>();

    @Transient
    private boolean newEntity = true;

    protected OrderEntity() {}

    OrderEntity(UUID id, UUID userId, UUID cartRevision, BigDecimal total, PaymentMode paymentMode,
                Map<UUID, OrderItem> lines) {
        this.id = id;
        this.userId = userId;
        this.cartRevision = cartRevision;
        this.claimedCartRevision = cartRevision;
        this.total = total;
        this.paymentMode = paymentMode;
        this.status = Status.PENDING;
        items.putAll(lines);
    }

    UUID userId() {
        return userId;
    }

    UUID cartRevision() {
        return cartRevision;
    }

    BigDecimal total() {
        return total;
    }

    Status status() {
        return status;
    }

    PaymentMode paymentMode() {
        return paymentMode;
    }

    void finish(Status result) {
        status = result;
        if (result != Status.CONFIRMED) {
            claimedCartRevision = null;
        }
    }

    Map<UUID, OrderItem> items() {
        return items;
    }

    enum Status { PENDING, CONFIRMED, OUT_OF_STOCK, PAYMENT_DECLINED }
    enum PaymentMode { APPROVE, DECLINE }

    @Embeddable
    static class OrderItem {
        @Column(nullable = false)
        private int quantity;
        @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
        private BigDecimal unitPrice;

        protected OrderItem() {}

        OrderItem(int quantity, BigDecimal unitPrice) {
            this.quantity = quantity;
            this.unitPrice = unitPrice;
        }

        int quantity() {
            return quantity;
        }

        BigDecimal unitPrice() {
            return unitPrice;
        }
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        newEntity = false;
    }
}
