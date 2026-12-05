-- Apply to System when selecting the default Python engine profile.
-- Yudao's filterDisableMenus also removes descendants of the disabled root.
UPDATE system_menu SET status=1 WHERE parent_id=0 AND type=1 AND path='/ai1' AND deleted=0 AND status=0;
