import api from './axios'

export interface Organization {
  id: number
  name: string
  multiBranchCashierAccess: boolean
  /** rev 94 — the Spare Parts module switch, off by default. */
  sparePartsEnabled: boolean
  /** rev 107 — receipt auto-fill trial, off by default. */
  receiptAutofillEnabled: boolean
  active: boolean
  createdAt: string
}

export interface AutofillStats {
  read: number
  failed: number
  confirmedUnchanged: number
  confirmedChanged: number
  skipped: number
}

export interface CreateOrgRequest {
  orgName: string
  ownerName: string
  ownerEmail: string
}

export interface OrgCreationResult {
  orgId: number
  orgName: string
  inviteToken: string
  inviteLink: string
}

export const adminApi = {
  listOrganizations() {
    return api.get<Organization[]>('/api/v1/admin/organizations')
  },

  createOrganization(data: CreateOrgRequest) {
    return api.post<OrgCreationResult>('/api/v1/admin/organizations', data)
  },

  getOrganization(id: number) {
    return api.get<Organization>(`/api/v1/admin/organizations/${id}`)
  },

  toggleActive(id: number, active: boolean) {
    return api.patch<Organization>(`/api/v1/admin/organizations/${id}`, { active })
  },

  setSparePartsEnabled(id: number, sparePartsEnabled: boolean) {
    return api.patch<Organization>(`/api/v1/admin/organizations/${id}`, { sparePartsEnabled })
  },

  setReceiptAutofillEnabled(id: number, receiptAutofillEnabled: boolean) {
    return api.patch<Organization>(`/api/v1/admin/organizations/${id}`, { receiptAutofillEnabled })
  },

  autofillStats(id: number) {
    return api.get<AutofillStats>(`/api/v1/admin/organizations/${id}/receipt-autofill-stats`)
  },

  deleteOrganization(id: number) {
    return api.delete<void>(`/api/v1/admin/organizations/${id}`)
  },
}
