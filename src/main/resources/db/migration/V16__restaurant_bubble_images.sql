-- Footer bubble images of the guest site, one URL per line, at most 6; null = use the logo.
alter table restaurant_settings add column bubble_image_urls varchar(2000);
