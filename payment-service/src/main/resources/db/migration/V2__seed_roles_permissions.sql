INSERT INTO roles (code, description, scope) VALUES
 ('SUPER_ADMIN',      'Platform administrator',            'PLATFORM'),
 ('COMPANY_ADMIN',    'Administers one company',           'COMPANY'),
 ('PAYMENT_MAKER',    'Creates payments and templates',    'COMPANY'),
 ('PAYMENT_APPROVER', 'Approves and releases payments',    'COMPANY'),
 ('VIEWER',           'Read-only access',                  'COMPANY');

INSERT INTO permissions (code, description) VALUES
 ('COMPANY_MANAGE',         'Create and manage companies'),
 ('COMPANY_VIEW',           'View company profile'),
 ('USER_MANAGE',            'Invite and manage company users'),
 ('ROLE_ASSIGN',            'Assign roles to company users'),
 ('ACCOUNT_VIEW',           'View company bank accounts'),
 ('ACCOUNT_MANAGE',         'Manage company bank account references'),
 ('BENEFICIARY_VIEW',       'View beneficiaries'),
 ('BENEFICIARY_MANAGE',     'Create and edit beneficiaries'),
 ('TEMPLATE_MANAGE',        'Manage payment templates'),
 ('PAYMENT_CREATE',         'Create payments'),
 ('PAYMENT_APPROVE',        'Approve payments'),
 ('PAYMENT_RELEASE',        'Release approved payments'),
 ('PAYMENT_VIEW',           'View payments'),
 ('APPROVAL_POLICY_MANAGE', 'Configure approval policies'),
 ('REPORT_VIEW',            'View reports'),
 ('AUDIT_VIEW',             'View audit logs');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM (VALUES
 ('SUPER_ADMIN','COMPANY_MANAGE'), ('SUPER_ADMIN','AUDIT_VIEW'),

 ('COMPANY_ADMIN','COMPANY_VIEW'), ('COMPANY_ADMIN','USER_MANAGE'),
 ('COMPANY_ADMIN','ROLE_ASSIGN'), ('COMPANY_ADMIN','ACCOUNT_VIEW'),
 ('COMPANY_ADMIN','ACCOUNT_MANAGE'), ('COMPANY_ADMIN','BENEFICIARY_VIEW'),
 ('COMPANY_ADMIN','BENEFICIARY_MANAGE'), ('COMPANY_ADMIN','TEMPLATE_MANAGE'),
 ('COMPANY_ADMIN','APPROVAL_POLICY_MANAGE'), ('COMPANY_ADMIN','PAYMENT_VIEW'),
 ('COMPANY_ADMIN','REPORT_VIEW'), ('COMPANY_ADMIN','AUDIT_VIEW'),

 ('PAYMENT_MAKER','ACCOUNT_VIEW'), ('PAYMENT_MAKER','BENEFICIARY_VIEW'),
 ('PAYMENT_MAKER','TEMPLATE_MANAGE'), ('PAYMENT_MAKER','PAYMENT_CREATE'),
 ('PAYMENT_MAKER','PAYMENT_VIEW'),

 ('PAYMENT_APPROVER','ACCOUNT_VIEW'), ('PAYMENT_APPROVER','BENEFICIARY_VIEW'),
 ('PAYMENT_APPROVER','PAYMENT_VIEW'), ('PAYMENT_APPROVER','PAYMENT_APPROVE'),
 ('PAYMENT_APPROVER','PAYMENT_RELEASE'),

 ('VIEWER','ACCOUNT_VIEW'), ('VIEWER','BENEFICIARY_VIEW'),
 ('VIEWER','PAYMENT_VIEW'), ('VIEWER','REPORT_VIEW')
) AS m(role_code, perm_code)
JOIN roles r       ON r.code = m.role_code
JOIN permissions p ON p.code = m.perm_code;