begin;
select plan(11);
select ok(not has_function_privilege('anon','public.ohpin_withdrawal(uuid,uuid,text)','execute'),
  'anon cannot drive withdrawal');
select ok(not has_function_privilege('authenticated','public.ohpin_withdrawal(uuid,uuid,text)','execute'),
  'the public endpoint is not callable with a user JWT');
select ok(not has_function_privilege('authenticated','private.ohpin_withdrawal(uuid,uuid,text)','execute'),
  'the privileged helper is also private');
select ok(has_function_privilege('service_role','public.ohpin_withdrawal(uuid,uuid,text)','execute'),
  'the server can drive withdrawal');

insert into auth.users (id, aud, role, is_anonymous, raw_user_meta_data, raw_app_meta_data)
values ('12000000-0000-0000-0000-000000000001','authenticated','authenticated',false,'{}','{}'),
       ('12000000-0000-0000-0000-000000000002','authenticated','authenticated',true,'{}','{}');
insert into public.courses(owner_id,title)
values ('12000000-0000-0000-0000-000000000001','withdrawal fixture');

create function pg_temp.step(n int, action text) returns text language sql as $$
  select public.ohpin_withdrawal('12000000-0000-0000-0000-000000000001',
    ('22000000-0000-0000-0000-00000000000'||n)::uuid, action)->>'status'
$$;
select is(public.ohpin_withdrawal('12000000-0000-0000-0000-000000000002',
  gen_random_uuid(),'claim')->>'status','denied','anonymous user rejected by DB');
select is(pg_temp.step(1,'claim'),'claimed','first writer wins');
select is(pg_temp.step(2,'release'),'busy','wrong lease cannot release');
select is(pg_temp.step(2,'claim'),'busy','second attempt waits');
update public.profiles set withdrawal_until=now()-interval '1 minute'
where id='12000000-0000-0000-0000-000000000001';
select is(pg_temp.step(2,'claim'),'claimed','a crashed process cannot hold a permanent lease');
select is(pg_temp.step(1,'next'),'busy','stale writer cannot advance');
select is(pg_temp.step(2,'next'),'ready','new lease can finish cleanup');
select * from finish();
rollback;
