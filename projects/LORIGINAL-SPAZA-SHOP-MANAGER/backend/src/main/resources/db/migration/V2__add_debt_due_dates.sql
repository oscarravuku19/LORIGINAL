ALTER TABLE debt_ledger ADD COLUMN due_date DATE;

-- New credit purchases are due 30 days after they are recorded.
-- Existing entries remain without a due date so historic debt is not
-- unexpectedly labelled overdue when this feature is first enabled.
