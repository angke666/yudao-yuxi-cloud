package cn.iocoder.yudao.module.aiplatform.controller.admin;

import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import cn.iocoder.yudao.module.aiplatform.studio.StudioSettings;
import cn.iocoder.yudao.module.aiplatform.workflow.ReviewSettings;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class AiMenuAccessControllerTest {
    @Test
    void managedTenantAcceptsNewEmployeesAndRejectsSharedServiceKeys() {
        StudioSettings studio = new StudioSettings();
        var one = new StudioSettings.Plane(URI.create("http://one.invalid"), "one", "a".repeat(32), null,
                true, false, "b".repeat(32));
        var other = new StudioSettings.Plane(URI.create("http://two.invalid"), "two", "b".repeat(32), null,
                true, false, "c".repeat(32));
        studio.setTenants(Map.of(1L, one));
        assertTrue(studio.isDedicated());
        assertEquals(StudioSettings.Provision.READY, studio.provision(new EmployeePrincipal(1, 987)));
        assertEquals(StudioSettings.Provision.TENANT_MISSING, studio.provision(new EmployeePrincipal(2, 987)));
        studio.setTenants(Map.of(1L, one, 2L, other));
        assertFalse(studio.isDedicated());
    }
    @Test
    void contractProvisioningUsesTenantAppInsteadOfPerEmployeeKeys() {
        StudioSettings studio = new StudioSettings();
        studio.setTenants(Map.of(7L, new StudioSettings.Plane(URI.create("http://test.invalid"), "test",
                "fixture", Map.of(3L, new StudioSettings.Member("native-user", "user")))));
        WorkshopProperties workshop = new WorkshopProperties();
        var tenant = new WorkshopProperties.Tenant();
        tenant.setAssistants(Map.of("support", "support-v1"));
        workshop.setTenants(Map.of(7L, tenant));
        ReviewSettings reviews = new ReviewSettings();
        reviews.setTenants(Map.of(7L, new ReviewSettings.Binding("v1","a","k","s",
                URI.create("http://test.invalid"), "contract-a", "fixture", true)));
        var api = new AiMenuAccessController(studio, workshop, reviews);
        assertEquals(new AiMenuAccessController.Access(true,false,true,true), api.forEmployee(new EmployeePrincipal(7,3)));
        assertEquals(new AiMenuAccessController.Access(false,false,true,true), api.forEmployee(new EmployeePrincipal(7,5)));
        assertEquals(new AiMenuAccessController.Access(false,false,false,false), api.forEmployee(new EmployeePrincipal(8,3)));
        reviews.setTenants(Map.of(7L, new ReviewSettings.Binding("v1", "a", "k", "s",
                URI.create("http://test.invalid"), "contract-a", "", false)));
        assertFalse(api.forEmployee(new EmployeePrincipal(7, 5)).reviews());
    }
}
