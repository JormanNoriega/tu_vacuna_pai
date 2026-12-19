import { currentAddresses, currentContacts, type Patient } from './api'

const patient: Patient = {
  id: 'p1',
  contacts: [{ id: 'c1', type: 'PHONE', value: '300', phoneKind: 'CELLPHONE', primary: true }],
  addresses: [{ id: 'a1', street: 'Calle 1', municipalityId: 'm', departmentId: 'd', countryId: 'co', primary: true }],
}

describe('patient contact payload', () => {
  it('envía solo los campos que acepta UpdatePatientContactRequest', () => {
    expect(currentContacts(patient)).toEqual([{ type: 'PHONE', value: '300', primary: true }])
    expect(currentAddresses(patient)).toEqual([
      { street: 'Calle 1', municipalityId: 'm', departmentId: 'd', countryId: 'co', locality: null, area: null, primary: true },
    ])
  })
})
