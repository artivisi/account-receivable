-- Parked gateway payments get a way out, and the facts that way out needs.
--
-- A payment AR cannot allocate by itself (over-payment, unknown charge, and from this version a
-- target that is CANCELLED, WRITTEN_OFF or PAID) is stored UNAPPLIED. Until now nothing could move
-- it: no screen allocated it and nothing recorded that it was returned to the payer, so the queue
-- only grew. An operator now allocates it to open receivables of the same debtor, or marks it
-- refunded.

-- 1. Whose money it is, when no charge says so.
--
-- A parked payment that names a charge belongs to that charge's debtor and these three stay null.
-- One that arrived under a consumerReference AR has no charge for carries nothing but a bank
-- reference and an amount: the operator establishes the debtor, and the VA and bank the payment
-- came through, from the gateway's record. The VA and bank are required because the upstream
-- payment event for a gateway payment cannot be emitted without them.
alter table cash_application add column id_debtor         varchar(36) references debtor (id);
alter table cash_application add column stated_va_number  varchar(64);
alter table cash_application add column stated_bank       varchar(64);

alter table cash_application
    add constraint chk_cash_application_stated_origin check (
        (id_debtor is null and stated_va_number is null and stated_bank is null)
     or (id_debtor is not null and stated_va_number is not null and stated_bank is not null));

-- 2. Money returned to the payer.
--
-- Null means nothing was refunded. A refund always takes the whole part still held, so the row is
-- finished afterwards: status REFUNDED when nothing was allocated, APPLIED when part of it was.
alter table cash_application add column refunded_amount   numeric(19,2);
alter table cash_application add column refunded_at       timestamptz;
alter table cash_application add column refund_note       varchar(255);
alter table cash_application add column refund_reference  varchar(128);

alter table cash_application
    add constraint chk_cash_application_refund check (
        (refunded_amount is null and refunded_at is null and refund_note is null and refund_reference is null)
     or (refunded_amount > 0 and refunded_at is not null and refund_note is not null and refund_reference is not null));

comment on column cash_application.id_debtor is
    'Debtor an operator assigned to a parked payment that names no charge. Null when the charge names the debtor.';
comment on column cash_application.refunded_amount is
    'Part of the payment returned to the payer. Null when nothing was. Not counted as held cash.';

-- 3. The charge mirror counts a parked payment.
--
-- charge.cumulative_paid is what the gateway received on the charge. A parked payment was received
-- there like any other, but parking did not add it. From this version it does, and a reversal
-- subtracts it, so the payments parked before today are added once here to keep the two in step.
update charge c
   set cumulative_paid = c.cumulative_paid + p.parked
  from (select id_charge, sum(amount) as parked
          from cash_application
         where status = 'UNAPPLIED' and id_charge is not null
         group by id_charge) p
 where p.id_charge = c.id;

-- 4. Who may resolve unapplied cash.
--
-- Separate from the role: allocating or refunding money is a finance decision that an OPERATOR or
-- an ADMIN does not hold by being one. Nobody holds it until an ADMIN grants it.
alter table app_user add column resolve_unapplied_cash boolean;
update app_user set resolve_unapplied_cash = false;
alter table app_user alter column resolve_unapplied_cash set not null;

comment on column app_user.resolve_unapplied_cash is
    'May allocate or refund parked (unapplied) payments. Granted per user by an ADMIN; no role implies it.';
