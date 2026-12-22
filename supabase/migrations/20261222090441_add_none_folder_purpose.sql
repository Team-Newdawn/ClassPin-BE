-- Keep existing purposes and labels, including folders that defaulted to Q&A.
alter table public.session_folders
  drop constraint session_folders_purpose_check,
  add constraint session_folders_purpose_check
    check (purpose in ('none', 'qa', 'feedback', 'education', 'brainstorming', 'other')),
  alter column purpose set default 'none';
