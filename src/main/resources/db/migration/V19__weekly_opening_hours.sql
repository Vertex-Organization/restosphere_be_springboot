-- Opening hours per weekday, set by the admin: 7 entries Monday..Sunday separated by ";", each
-- "HH:mm-HH:mm" (a close at or before the open runs past midnight) or "off" for a weekly day off.
-- null = the old single range in opening_hours applies to every day.
alter table restaurant_settings add column weekly_hours varchar(255);
