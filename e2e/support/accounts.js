// The published demo team (README, "Try it"). In demo mode they sign in with their password alone.
import { randomBytes } from 'node:crypto';
export const OWNER = { email: 'admin@ecommerce.local', password: 'Admin123!', fullName: 'Aras Kos' };
export const MANAGER = { email: 'manager@ecommerce.local', password: 'Manager123!', fullName: 'Karolina Wrona' };
export const WAREHOUSE = { email: 'warehouse@ecommerce.local', password: 'Warehouse123!', fullName: 'Bartek Lis' };
export const SALES = { email: 'sales@ecommerce.local', password: 'Sales123!', fullName: 'Ola Mazur' };

/**
 * A unique, unguessable suffix (letters and digits), so tests can run again against the same database. It also
 * goes into the passwords of the accounts the tests create, so it comes from a cryptographic source.
 */
export const unique = () => randomBytes(6).toString('hex');
