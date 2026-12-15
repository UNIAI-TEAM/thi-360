package vn.unicom.thi360.support.workflow;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.CalendarResponse;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.OverviewResponse;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.SaveRequest;

@Tag(name = "Support Holidays", description = "Quản trị ngày nghỉ lễ để tính hạn xử lý")
@RestController
@RequestMapping("/api/v1/admin/support/holidays")
class BusinessCalendarController {

    private final BusinessCalendarService service;

    BusinessCalendarController(BusinessCalendarService service) {
        this.service = service;
    }

    @GetMapping
    @RequirePermission(anyOf = {Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MANAGE})
    @Operation(operationId = "listSupportHolidayYears", summary = "Danh sách năm lịch nghỉ lễ và trạng thái phủ năm hiện tại, năm sau")
    public OverviewResponse listSupportHolidayYears() {
        return service.overview();
    }

    @GetMapping("/{year}")
    @RequirePermission(anyOf = {Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MANAGE})
    @Operation(operationId = "getSupportHolidayCalendar", summary = "Xem lịch nghỉ lễ của một năm")
    public CalendarResponse getSupportHolidayCalendar(@PathVariable int year) {
        return service.getYear(year);
    }

    @PutMapping("/{year}")
    @RequirePermission(Permissions.SUPPORT_MANAGE)
    @Operation(operationId = "saveSupportHolidayCalendar", summary = "Lưu lịch nghỉ lễ của một năm")
    public CalendarResponse saveSupportHolidayCalendar(
            @PathVariable int year, @RequestBody SaveRequest request) {
        return service.saveYear(year, request);
    }
}
