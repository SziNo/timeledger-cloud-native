import { TenantSettings } from '../tenant.service';
import { MemberView, Project } from './admin-api';

/** Invented people of an invented company, for the admin pages' tests. */
export const ADA = '00000000-0000-0000-0000-00000000000a';
export const BO = '00000000-0000-0000-0000-00000000000b';
export const CY = '00000000-0000-0000-0000-00000000000c';
export const DI = '00000000-0000-0000-0000-00000000000d';

export function members(): MemberView[] {
  const member = (
    id: string,
    displayName: string,
    role: string,
    changes: Partial<MemberView> = {},
  ): MemberView => ({
    id,
    displayName,
    email: `${displayName.split(' ')[0].toLowerCase()}@example.com`,
    role,
    approverId: null,
    active: true,
    signedIn: true,
    version: 1,
    ...changes,
  });
  return [
    member(ADA, 'Ada Admin', 'admin'),
    member(BO, 'Bo Manager', 'manager', { approverId: ADA }),
    member(CY, 'Cy Member', 'member', { approverId: BO, version: 7 }),
    member(DI, 'Di Gone', 'manager', { active: false, signedIn: false }),
  ];
}

export const PROJECT: Project = {
  id: '00000000-0000-0000-0000-0000000000p1',
  name: 'Harbour app',
  leadId: BO,
  archived: false,
  version: 3,
};

export const SETTINGS: TenantSettings = {
  name: 'Example Ltd',
  roundingMinutes: 15,
  timeZone: 'Europe/Budapest',
  version: 2,
  weekStart: 1,
  weekStartLocked: false,
};
