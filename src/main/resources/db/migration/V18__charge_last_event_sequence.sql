-- The gateway numbers a charge's webhook events from 1 without gaps and delivers them in that
-- order. One exception remains: an event whose delivery failed for good is not held against later
-- ones, and when an operator replays it, it arrives after them carrying the charge status of the
-- moment it happened. Applying that status would put the mirror back in the past.
--
-- So the mirror keeps the highest sequence whose status it has taken, and takes a status only from
-- an event above it. The money in a late event is still applied: two payments on one charge are
-- independent of each other, whatever order they arrive in.
--
-- Null means no numbered event has been applied to the row: every charge that exists today, and
-- any charge whose events were all queued before the gateway began numbering them.
alter table charge add column last_event_sequence bigint;

comment on column charge.last_event_sequence is
    'Highest gateway webhook sequence whose chargeStatus was mirrored onto this row. Null until a numbered event is applied.';
