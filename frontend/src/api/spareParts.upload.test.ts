import { afterEach, describe, expect, it } from 'vitest'
import type { InternalAxiosRequestConfig } from 'axios'
import api from './axios'
import { sparePartsApi } from './spareParts'

// The client defaults to JSON. Without an override axios turns a FormData body into a JSON
// string and the file is silently lost, so assert on what actually reaches the adapter.
describe('spare parts Excel upload request', () => {
  const originalAdapter = api.defaults.adapter

  afterEach(() => {
    api.defaults.adapter = originalAdapter
  })

  it('sends the file itself as multipart, not as JSON', async () => {
    let sent: InternalAxiosRequestConfig | undefined
    api.defaults.adapter = async (config) => {
      sent = config
      return { data: {}, status: 200, statusText: 'OK', headers: {}, config }
    }

    await sparePartsApi.previewImport(new File(['bytes'], 'stock.xlsx'), 'ADD')

    expect(sent?.data).toBeInstanceOf(FormData)
    expect((sent?.data as FormData).get('file')).toBeInstanceOf(File)
    expect(String(sent?.headers.getContentType())).toContain('multipart/form-data')
  })
})
