if (!window.supabaseClient && window.supabase && typeof window.supabase.createClient === 'function') {
    window.supabaseClient = window.supabase.createClient(
        'https://upfrofppponiqffbssqb.supabase.co',
        'sb_publishable_tZyxrTJrpd_OD5-TKUkT8Q__DnuY0tj'
    );
}