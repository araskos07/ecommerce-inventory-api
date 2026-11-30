// The published demo team (README, "Try it"). In demo mode they sign in with their password alone.
export const OWNER = { email: 'admin@ecommerce.local', password: 'Admin123!', name: 'Owner' };
export const MANAGER = { email: 'manager@ecommerce.local', password: 'Manager123!', name: 'Manager' };
export const WAREHOUSE = { email: 'warehouse@ecommerce.local', password: 'Warehouse123!', name: 'Warehouse' };
export const SALES = { email: 'sales@ecommerce.local', password: 'Sales123!', name: 'Sales' };

/** A unique suffix, so tests can run again against the same database. */
export const unique = () => `${Date.now().toString(36)}${Math.floor(Math.random() * 1296).toString(36)}`;
