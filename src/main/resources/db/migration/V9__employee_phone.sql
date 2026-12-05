alter table employees add column phone varchar(30);
alter table employees add constraint uq_employees_phone unique (phone);
