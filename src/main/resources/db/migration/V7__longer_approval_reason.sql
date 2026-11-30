-- A purchase note (up to 500 characters) becomes the reason of its approval request, so the reason
-- needs the same length; a long note used to fail only when the purchase needed approval.
alter table approval_requests alter column reason type varchar(500);
