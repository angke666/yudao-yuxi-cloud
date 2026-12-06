package cn.iocoder.yudao.module.aiplatform.security;

import cn.iocoder.yudao.framework.common.biz.system.permission.PermissionCommonApi;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.springframework.stereotype.Component;


@Component
public class EmployeeAccess {
    private final PermissionCommonApi permissions;
    private final AdminUserApi users;

    public EmployeeAccess(PermissionCommonApi permissions, AdminUserApi users) {
        this.permissions = permissions;
        this.users = users;
    }
    public long departmentOfActive(long employee) {
        Long department = users.validateUser(employee).getDeptId();
        return department == null ? 0 : department;
    }
    public boolean has(long employee, String action) {
        return Boolean.TRUE.equals(permissions.hasAnyPermissions(employee, action).getCheckedData());
    }
}
