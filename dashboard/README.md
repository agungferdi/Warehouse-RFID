# RFID Warehouse dashboard

A read-only web view of the warehouse: where every tagged item is, what's missing, and who did what.
React + Vite + TypeScript, talking straight to Supabase.

## Run it

```bash
cp .env.example .env.local   # then fill in the Supabase URL and publishable key
npm install
npm run dev                  # http://localhost:5173
```

Log in with the same account you use on the C72 handheld.

## What's on the page

- **Warehouse floor**: one bay per location, one dot per tagged item, coloured by status
  (green in stock, blue checked out, amber missing). Point at a dot to see the item.
  Items with no location sit in the dashed "No location" bay.
- **Products**: counts per catalog product.
- **Recent activity**: registrations, counts, moves and check-outs from the handhelds.

Data refreshes every 30 seconds, or on **Refresh**.

## How it reads data

- `products`, `items`, `activities`: direct reads, allowed by read-only RLS policies.
- Operator names: `app_user_directory(token)` RPC, which needs a valid login session
  (the `users` table itself stays locked because it holds password hashes).
- Login and logout: `app_login` / `app_logout` RPCs, shared with the Android app.

The SQL for these lives in `../supabase/migrations/`.
