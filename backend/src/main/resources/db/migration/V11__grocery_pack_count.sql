-- how many of an item one package holds (a box of taco shells: 12, a tomato: 1), so a list's
-- "12 taco shells" costs one box, not twelve boxes. Prices saved before this have no count, and
-- are estimated again the next time they're used.
alter table grocery_prices add column pack_count integer;
