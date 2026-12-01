package com.example.orders.workflow;

import io.temporal.common.SearchAttributeKey;

/** Must be registered on the server, e.g. `temporal server start-dev --search-attribute OrderStatus=Keyword ...`. */
public final class OrderSearchAttributes {

    public static final SearchAttributeKey<String> ORDER_STATUS = SearchAttributeKey.forKeyword("OrderStatus");
    public static final SearchAttributeKey<String> CUSTOMER_ID = SearchAttributeKey.forKeyword("CustomerId");

    private OrderSearchAttributes() {
    }
}
