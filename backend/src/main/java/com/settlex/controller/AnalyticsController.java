package com.settlex.controller;

import com.settlex.dto.AnalyticsDtos;
import com.settlex.security.SecurityUser;
import com.settlex.service.AnalyticsService;
import com.settlex.service.DashboardService;
import com.settlex.service.GroupAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Analytics", description = "Group analytics and personal dashboard")
public class AnalyticsController {

    private final AnalyticsService analyticsService;
    private final DashboardService dashboardService;
    private final GroupAccessService groupAccessService;

    public AnalyticsController(AnalyticsService analyticsService,
                               DashboardService dashboardService,
                               GroupAccessService groupAccessService) {
        this.analyticsService = analyticsService;
        this.dashboardService = dashboardService;
        this.groupAccessService = groupAccessService;
    }

    @GetMapping("/groups/{groupId}/analytics")
    @Operation(summary = "Group analytics: totals, categories, monthly trend, member spending and settlement history")
    public AnalyticsDtos.GroupAnalyticsResponse groupAnalytics(@AuthenticationPrincipal SecurityUser user,
                                                               @PathVariable Long groupId) {
        groupAccessService.requireMember(groupId, user.getId());
        return analyticsService.getGroupAnalytics(groupId);
    }

    @GetMapping("/dashboard")
    @Operation(summary = "Personal dashboard: per-currency totals, group cards, recent expenses and pending settlements")
    public AnalyticsDtos.DashboardResponse dashboard(@AuthenticationPrincipal SecurityUser user) {
        return dashboardService.getDashboard(user.getId());
    }
}
