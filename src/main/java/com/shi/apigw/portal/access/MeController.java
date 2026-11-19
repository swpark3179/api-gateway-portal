package com.shi.apigw.portal.access;

import com.shi.apigw.portal.access.AccessViews.EffectivePermissions;
import com.shi.apigw.portal.access.AccessViews.EnvInfo;
import com.shi.apigw.portal.access.AccessViews.GroupRef;
import com.shi.apigw.portal.access.AccessViews.PermissionInfo;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.gateway.GatewayProperties;
import java.util.Arrays;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 사용자가 자기 권한을 확인하는 API. */
@RestController
@RequestMapping("/api/me")
public class MeController {

    private final UserAccountService userService;
    private final GatewayProperties gatewayProperties;

    public MeController(UserAccountService userService, GatewayProperties gatewayProperties) {
        this.userService = userService;
        this.gatewayProperties = gatewayProperties;
    }

    /**
     * 내 소속 그룹 + 유효 권한. 화면에서 권한 이름을 그리도록 카탈로그도 함께 준다.
     */
    @GetMapping("/permissions")
    public MyPermissions permissions(@AuthenticationPrincipal PortalPrincipal me) {
        AccessViews.UserDetail d = userService.detail(me.userId());
        return new MyPermissions(d.groups(), d.effective(),
                Arrays.stream(PermissionCode.values()).map(PermissionInfo::of).toList(),
                Arrays.stream(GatewayEnv.values()).map(e -> new EnvInfo(e, gatewayProperties.label(e))).toList());
    }

    public record MyPermissions(List<GroupRef> groups, EffectivePermissions effective,
                                List<PermissionInfo> permissions, List<EnvInfo> envs) {
    }
}
