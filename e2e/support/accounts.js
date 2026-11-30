// The published demo team (README, "Try it"). In demo mode they sign in with their password alone.
export const OWNER = { email: 'admin@ecommerce.local', password: 'Admin123!', fullName: 'Aras Kos' };
export const MANAGER = { email: 'manager@ecommerce.local', password: 'Manager123!', fullName: 'Karolina Wrona' };
export const WAREHOUSE = { email: 'warehouse@ecommerce.local', password: 'Warehouse123!', fullName: 'Bartek Lis' };
export const SALES = { email: 'sales@ecommerce.local', password: 'Sales123!', fullName: 'Ola Mazur' };

/** A unique suffix, so tests can run again against the same database. */
export const unique = () => `${Date.now().toString(36)}${Math.floor(Math.random() * 1296).toString(36)}`;
