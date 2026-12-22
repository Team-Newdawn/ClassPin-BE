begin;

select plan(9);

insert into auth.users (id, aud, role, email, email_confirmed_at, raw_app_meta_data, is_anonymous)
values ('11000000-0000-0000-0000-000000000022', 'authenticated', 'authenticated',
        'folder-purpose@test.local', now(), '{"provider":"email","providers":["email"]}', false);

set local role authenticated;
select set_config('request.jwt.claim.sub', '11000000-0000-0000-0000-000000000022', true);
select set_config('request.jwt.claim.role', 'authenticated', true);

insert into public.session_folders (owner_id, name) values (auth.uid(), 'Default');

select is((select purpose from public.session_folders where owner_id = auth.uid()),
          'none', 'omitted purpose defaults to none');
select is((select purpose_label from public.session_folders where owner_id = auth.uid()),
          null, 'default folder has no label');
select throws_ok($$update public.session_folders set purpose = null where owner_id = auth.uid()$$,
                 '23502', null, 'explicit SQL null is not a purpose');
select throws_ok($$update public.session_folders set purpose = '' where owner_id = auth.uid()$$,
                 '23514', null, 'empty purpose is rejected');
select throws_ok($$update public.session_folders set purpose_label = 'custom' where owner_id = auth.uid()$$,
                 '23514', null, 'none cannot have a label');

update public.session_folders set purpose = 'other' where owner_id = auth.uid();
select throws_ok($$update public.session_folders set purpose_label = '   ' where owner_id = auth.uid()$$,
                 '23514', null, 'blank label is rejected');
select lives_ok($$update public.session_folders set purpose_label = ' 강 ' where owner_id = auth.uid()$$,
                'one character after trimming is allowed');
select lives_ok($$update public.session_folders set purpose_label = ' ' || repeat('강', 40) || ' '
                  where owner_id = auth.uid()$$, '40 characters after trimming are allowed');
select throws_ok($$update public.session_folders set purpose_label = repeat('강', 41) where owner_id = auth.uid()$$,
                 '23514', null, '41 characters are rejected');

select * from finish();
rollback;
