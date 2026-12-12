import Foundation
precondition(LabBLEIdentity.catalog.count == 71)
precondition(LabBLEIdentity.code(Data([0x13,0x01])) == 0x113)
precondition(LabBLEIdentity.code(Data([0x07])) == 0x07)
precondition(LabBLEIdentity.code(Data([0x01,0x13])) == nil)
precondition(LabBLEIdentity.catalog[0x113]?.artwork == "ultraviolet")
precondition(LabBLEIdentity.name(Data([65,0])) == "A")
precondition(LabBLEIdentity.name(Data([0xff])) == nil)
print("LAB BLE identity checks passed")
