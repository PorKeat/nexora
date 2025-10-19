package com.nexora.notifications.dto;

import java.util.List;

public record NotificationPage(List<NotificationView> items, long total, int page, int size, int totalPages, long unreadCount) {
}
