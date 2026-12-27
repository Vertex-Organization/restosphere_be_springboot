-- A merged bill shows one representative table; dishes ordered for the bill land on its session.
-- Null means "the first table of the bill" (earliest session).
alter table bills add column representative_session_id uuid;
alter table bills add constraint fk_bills_representative_session
    foreign key (representative_session_id) references table_sessions (id) on delete set null;
