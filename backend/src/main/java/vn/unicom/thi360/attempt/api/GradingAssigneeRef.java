package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "GradingAssigneeRef", description = "Thông tin người được giao chấm (ẩn ID)")
public record GradingAssigneeRef(String fullName, String email) {}
