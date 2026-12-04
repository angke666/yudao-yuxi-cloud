-- Grant this page to the employee roles and tenant packages that may use configured assistants.
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '企业助手','ai-platform:assistant:use',2,3,m.id,'assistants','ep:chat-dot-round','ai-platform/assistant/index','EnterpriseAssistant',0
FROM system_menu m WHERE m.path='/ai-workshop' AND m.deleted=0
AND NOT EXISTS(SELECT 1 FROM system_menu c WHERE c.parent_id=m.id AND c.path='assistants' AND c.deleted=0);
