-- Register the single-engine creation page. Grant the directory and page to the intended packages and roles.
START TRANSACTION;
INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, keep_alive)
SELECT 'AI 创作', '', 1, 70, 0, '/ai-workshop', 'ep:edit-pen', NULL, NULL, 0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=0 AND path='/ai-workshop' AND deleted=0);
SET @creation_root=(SELECT id FROM system_menu WHERE parent_id=0 AND path='/ai-workshop' AND deleted=0);
INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, keep_alive)
SELECT '创作坊', 'ai-platform:creation:use', 2, 1, @creation_root, 'works', 'ep:document', 'ai-platform/creation/index', 'YuxiCreationWorkshop', 0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@creation_root AND path='works' AND deleted=0);
COMMIT;
