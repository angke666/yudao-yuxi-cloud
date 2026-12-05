package cn.iocoder.yudao.module.aiplatform.mobile;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MobileApplicationsTest {
    private final MobileApplications.Channel staged =
            new MobileApplications.Channel(120, 100, 25, "https://example.com/app", "新版");

    @Test void minimumOverridesRolloutAndCurrentBuildNeverDowngrades() {
        assertEquals("required", MobileApplications.update(staged, 99, 99).action());
        assertEquals("available", MobileApplications.update(staged, 100, 24).action());
        assertEquals("none", MobileApplications.update(staged, 100, 25).action());
        assertEquals("", MobileApplications.update(staged, 120, 0).url());
        assertEquals("none", MobileApplications.update(staged, 130, 0).action());
        assertThrows(ServiceException.class, () -> MobileApplications.update(staged, -1, 0));
    }

    @Test void nativeUpdateRequiresAUsableDestination() {
        assertThrows(ServiceException.class, () -> new MobileApplications.Channel(1, 2, 0, "", "").validate());
        assertThrows(ServiceException.class, () -> new MobileApplications.Channel(1, 1, 100, "", "").validate());
        assertThrows(ServiceException.class, () -> new MobileApplications.Channel(1, 1, 100, "file:///update", "").validate());
        assertDoesNotThrow(staged::validate);
    }
}
