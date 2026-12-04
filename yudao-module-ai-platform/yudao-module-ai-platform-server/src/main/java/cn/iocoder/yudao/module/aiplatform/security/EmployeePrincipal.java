package cn.iocoder.yudao.module.aiplatform.security;

import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;

/** Identity for native employee AI routes. Both scopes come from authenticated Yudao context. */
public record EmployeePrincipal(long tenant, long employee) {
    public static EmployeePrincipal current() {
        var user = SecurityFrameworkUtils.getLoginUser();
        if (user == null) throw new ServiceException(401, "请先登录");
        Long tenant = TenantContextHolder.getRequiredTenantId();
        if (!UserTypeEnum.ADMIN.getValue().equals(user.getUserType())
                || !tenant.equals(user.getTenantId()))
            throw new ServiceException(403, "需要所属租户的员工身份");
        return new EmployeePrincipal(tenant, user.getId());
    }
}
