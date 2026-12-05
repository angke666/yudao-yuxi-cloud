-- Apply to the System datasource. Assign package and role permissions in Yudao.
START TRANSACTION;
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,keep_alive)
SELECT '移动应用管理','',1,71,0,'/mobile-ops','ep:iphone',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=0 AND path='/mobile-ops' AND deleted=0);
SET @mobile_root=(SELECT id FROM system_menu WHERE parent_id=0 AND path='/mobile-ops' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '应用配置','mobile-app:settings:query',2,1,@mobile_root,'settings','ep:setting','mobile-app/settings/index','MobileAppSettings',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@mobile_root AND path='settings' AND deleted=0);
SET @mobile_page=(SELECT id FROM system_menu WHERE parent_id=@mobile_root AND path='settings' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '发布应用配置','mobile-app:settings:publish',3,1,@mobile_page,'',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@mobile_page AND permission='mobile-app:settings:publish' AND deleted=0);
COMMIT;
