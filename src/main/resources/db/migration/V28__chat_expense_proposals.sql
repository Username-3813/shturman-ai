-- Предложение хранится отдельно от произвольного текста/metadata сообщения.
-- Чек подтверждения неизменяем, в том числе после удаления самого расхода.
ALTER TABLE chat_messages ADD CONSTRAINT uq_chat_messages_trip_message UNIQUE (trip_id,id);
CREATE TABLE chat_expense_proposals (
    id BIGSERIAL PRIMARY KEY,
    trip_id BIGINT NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
    source_message_id BIGINT NOT NULL UNIQUE,
    assistant_message_id BIGINT NOT NULL UNIQUE,
    amount NUMERIC(12,2) NOT NULL CHECK (amount>0),
    category VARCHAR(20) NOT NULL CHECK (category IN ('FOOD','TICKETS','TRANSPORT','ENTERTAINMENT','OTHER')),
    currency CHAR(3) NOT NULL DEFAULT 'RUB' CHECK (currency='RUB'),
    -- Снимок выбранного дня, не обнуляется при удалении дня.
    day_plan_id BIGINT,
    day_date DATE,
    note VARCHAR(500) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPLIED','REJECTED')),
    created_at TIMESTAMP NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    handled_at TIMESTAMP,
    -- Исторический ID результата, не FK: повтор после удаления расхода не создаёт расход заново.
    applied_expense_id BIGINT UNIQUE,
    CONSTRAINT fk_chat_expense_source FOREIGN KEY (trip_id,source_message_id)
        REFERENCES chat_messages(trip_id,id) ON DELETE CASCADE,
    CONSTRAINT fk_chat_expense_assistant FOREIGN KEY (trip_id,assistant_message_id)
        REFERENCES chat_messages(trip_id,id) ON DELETE CASCADE,
    CONSTRAINT chk_chat_expense_distinct_messages CHECK (source_message_id<>assistant_message_id),
    CONSTRAINT chk_chat_expense_day CHECK ((day_plan_id IS NULL)=(day_date IS NULL)),
    CONSTRAINT chk_chat_expense_duration CHECK (expires_at>created_at),
    CONSTRAINT chk_chat_expense_receipt CHECK (
        (status='PENDING' AND handled_at IS NULL AND applied_expense_id IS NULL)
        OR (status='APPLIED' AND handled_at IS NOT NULL AND applied_expense_id IS NOT NULL)
        OR (status='REJECTED' AND handled_at IS NOT NULL AND applied_expense_id IS NULL))
);
CREATE INDEX idx_chat_expense_proposals_trip ON chat_expense_proposals(trip_id);
ALTER TABLE expenses ADD COLUMN chat_expense_proposal_id BIGINT UNIQUE
    REFERENCES chat_expense_proposals(id) ON DELETE SET NULL;
ALTER TABLE expenses ADD CONSTRAINT chk_expenses_chat_proposal CHECK (chat_expense_proposal_id IS NULL OR source='CHAT');
