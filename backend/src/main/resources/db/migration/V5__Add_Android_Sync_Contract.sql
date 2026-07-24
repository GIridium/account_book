-- Android sync V5 is personal-book only. Historical identifiers are derived
-- exclusively from table-specific fixed namespaces and non-sensitive row IDs.
ALTER TABLE categories ADD COLUMN code VARCHAR(64);

UPDATE categories
SET code = CASE
    WHEN type = 'EXPENSE' AND name = '餐饮' THEN 'expense.food'
    WHEN type = 'EXPENSE' AND name = '交通' THEN 'expense.transport'
    WHEN type = 'EXPENSE' AND name = '购物' THEN 'expense.shopping'
    WHEN type = 'EXPENSE' AND name = '娱乐' THEN 'expense.entertainment'
    WHEN type = 'EXPENSE' AND name = '学习' THEN 'expense.study'
    WHEN type = 'EXPENSE' AND name = '住房' THEN 'expense.housing'
    WHEN type = 'EXPENSE' AND name = '医疗' THEN 'expense.medical'
    WHEN type = 'EXPENSE' AND name = '其他' THEN 'expense.other'
    WHEN type = 'INCOME' AND name = '工资收入' THEN 'income.salary'
    WHEN type = 'INCOME' AND name = '加班收入' THEN 'income.overtime'
    WHEN type = 'INCOME' AND name = '奖金收入' THEN 'income.bonus'
    WHEN type = 'INCOME' AND name = '兼职收入' THEN 'income.part_time'
    WHEN type = 'INCOME' AND name = '经营所得' THEN 'income.business'
    WHEN type = 'INCOME' AND name = '投资收入' THEN 'income.investment'
    WHEN type = 'INCOME' AND name = '礼金收入' THEN 'income.gift'
    WHEN type = 'INCOME' AND name = '其他' THEN 'income.other'
END
WHERE user_id IS NULL;

UPDATE categories
SET code = 'user.' || (
    substring(md5('account-book:v5:category-code:' || id::text) FROM 1 FOR 12)
    || 'f'
    || substring(md5('account-book:v5:category-code:' || id::text) FROM 14 FOR 3)
    || 'a'
    || substring(md5('account-book:v5:category-code:' || id::text) FROM 18 FOR 15)
)::uuid::text
WHERE user_id IS NOT NULL;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM categories WHERE code IS NULL) THEN
        RAISE EXCEPTION 'V5 cannot map every historical system category to a stable code';
    END IF;
END
$$;

ALTER TABLE categories ALTER COLUMN code SET NOT NULL;
ALTER TABLE categories ADD CONSTRAINT uq_categories_code UNIQUE (code);

ALTER TABLE bills
    ADD COLUMN client_transaction_id UUID,
    ADD COLUMN book_key VARCHAR(32) DEFAULT 'personal',
    ADD COLUMN version BIGINT DEFAULT 1,
    ADD COLUMN last_mutation_id UUID;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM bills WHERE shared_book_id IS NOT NULL) THEN
        RAISE EXCEPTION 'V5 personal-book migration cannot backfill historical shared bills';
    END IF;
END
$$;

UPDATE bills
SET client_transaction_id = (
        substring(md5('account-book:v5:synthetic:bill:client:' || id::text) FROM 1 FOR 12)
        || 'f'
        || substring(md5('account-book:v5:synthetic:bill:client:' || id::text) FROM 14 FOR 3)
        || 'a'
        || substring(md5('account-book:v5:synthetic:bill:client:' || id::text) FROM 18 FOR 15)
    )::uuid,
    last_mutation_id = (
        substring(md5('account-book:v5:synthetic:bill:last-mutation:' || id::text) FROM 1 FOR 12)
        || 'f'
        || substring(md5('account-book:v5:synthetic:bill:last-mutation:' || id::text) FROM 14 FOR 3)
        || 'a'
        || substring(md5('account-book:v5:synthetic:bill:last-mutation:' || id::text) FROM 18 FOR 15)
    )::uuid;

ALTER TABLE bills
    ALTER COLUMN client_transaction_id SET NOT NULL,
    ALTER COLUMN book_key SET NOT NULL,
    ALTER COLUMN version SET NOT NULL,
    ALTER COLUMN last_mutation_id SET NOT NULL;
ALTER TABLE bills
    ADD CONSTRAINT ck_bills_personal_book CHECK (book_key = 'personal'),
    ADD CONSTRAINT ck_bills_version_positive CHECK (version > 0),
    ADD CONSTRAINT uq_bills_user_client_transaction UNIQUE (user_id, client_transaction_id);

ALTER TABLE budgets
    ADD COLUMN client_transaction_id UUID,
    ADD COLUMN book_key VARCHAR(32) DEFAULT 'personal',
    ADD COLUMN category_code VARCHAR(64),
    ADD COLUMN version BIGINT DEFAULT 1,
    ADD COLUMN last_mutation_id UUID;

UPDATE budgets budget
SET category_code = category.code
FROM categories category
WHERE category.user_id IS NULL
  AND category.type = 'EXPENSE'
  AND category.name = budget.category_name;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM budgets WHERE category_code IS NULL) THEN
        RAISE EXCEPTION 'V5 cannot uniquely map every historical budget category';
    END IF;
END
$$;

UPDATE budgets
SET client_transaction_id = (
        substring(md5('account-book:v5:synthetic:budget:client:' || id::text) FROM 1 FOR 12)
        || 'f'
        || substring(md5('account-book:v5:synthetic:budget:client:' || id::text) FROM 14 FOR 3)
        || 'a'
        || substring(md5('account-book:v5:synthetic:budget:client:' || id::text) FROM 18 FOR 15)
    )::uuid,
    last_mutation_id = (
        substring(md5('account-book:v5:synthetic:budget:last-mutation:' || id::text) FROM 1 FOR 12)
        || 'f'
        || substring(md5('account-book:v5:synthetic:budget:last-mutation:' || id::text) FROM 14 FOR 3)
        || 'a'
        || substring(md5('account-book:v5:synthetic:budget:last-mutation:' || id::text) FROM 18 FOR 15)
    )::uuid;

ALTER TABLE budgets DROP CONSTRAINT uq_user_category_budget;
ALTER TABLE budgets
    ALTER COLUMN client_transaction_id SET NOT NULL,
    ALTER COLUMN book_key SET NOT NULL,
    ALTER COLUMN category_code SET NOT NULL,
    ALTER COLUMN version SET NOT NULL,
    ALTER COLUMN last_mutation_id SET NOT NULL;
ALTER TABLE budgets
    ADD CONSTRAINT ck_budgets_personal_book CHECK (book_key = 'personal'),
    ADD CONSTRAINT ck_budgets_version_positive CHECK (version > 0),
    ADD CONSTRAINT uq_budgets_user_category_code UNIQUE (user_id, category_code),
    ADD CONSTRAINT uq_budgets_user_client_transaction UNIQUE (user_id, client_transaction_id);
