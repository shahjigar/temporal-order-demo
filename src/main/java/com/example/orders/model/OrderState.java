package com.example.orders.model;

import java.util.ArrayList;
import java.util.List;

/** Live view of an order, returned by the workflow query. Answers "what happened to order X?". */
public class OrderState {

    public record TimelineEvent(String at, String step, String message) {
    }

    public String orderId;
    public String customerId;
    public OrderStatus status = OrderStatus.RECEIVED;
    public String currentStep;
    public String authorizationId;
    public String reservationId;
    public String trackingNumber;
    public String failureReason;
    public List<TimelineEvent> timeline = new ArrayList<>();
}
