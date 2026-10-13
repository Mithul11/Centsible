package com.centsible.core.plan;

import com.centsible.core.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.UUID;

/** One line of a monthly plan. */
@Entity
@Table(name = "plan_item")
class PlanItem {

    @Id
    private UUID id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "plan_id", nullable = false, updatable = false)
    private MonthlyPlan plan;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PlanLine.Kind kind;

    @Column(nullable = false, length = 64)
    private String category;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    protected PlanItem() {
    }

    PlanItem(UUID id, MonthlyPlan plan, int lineNo, PlanLine.Kind kind, String category, Money amount) {
        this.id = id;
        this.plan = plan;
        this.lineNo = lineNo;
        this.kind = kind;
        this.category = category;
        this.amount = amount.toBigDecimal();
    }

    PlanLine.Kind getKind() {
        return kind;
    }

    String getCategory() {
        return category;
    }

    BigDecimal getAmount() {
        return amount;
    }
}
