"""Dzieli klasy testów backendu na części, które w deploy.yml idą równolegle na osobnych maszynach.

Użycie: python3 backend_test_shard.py <numer części od 1> <liczba części>
Wypisuje wzorce dla Surefire (-Dsurefire.includesFile), po jednym w wierszu.

Nowa klasa testów trafia do którejś części sama, niczego nie trzeba tu dopisywać. WEIGHTS tylko wyrównuje czasy:
gdy jedna część trwa wyraźnie dłużej od reszty, dopisz jej najcięższe klasy (sekundy z logu testów).
"""

import sys
from pathlib import Path

TESTS = Path(__file__).resolve().parents[2] / "backend" / "src" / "test" / "java"

# Te same nazwy, które Surefire bierze domyślnie.
NAMES = ("*Tests.java", "*Test.java", "Test*.java", "*TestCase.java")

DEFAULT_WEIGHT = 2
# Sekundy z pełnego przebiegu (20.12.2026), razem ze startem własnego kontekstu Springa.
WEIGHTS = {
    "AgentMacroIntegrationTests": 68,
    "OfferBoardIntegrationTests": 58,
    "AssistantIntegrationTests": 53,
    "SaleFixIntegrationTests": 51,
    "PluPriorityIntegrationTests": 34,
    "DeliveryAutomationIntegrationTests": 25,
    "ChatIntegrationTests": 21,
    "ProduceOrderIntegrationTests": 20,
    "AuthAndRolesIntegrationTests": 15,
    "DataEntryIntegrationTests": 15,
    "KsefIntegrationTests": 15,
    "BaseDeliveryIntegrationTests": 13,
    "WhatsAppDeliveryIntegrationTests": 12,
    "LowMarginIntegrationTests": 11,
    "PeriodSalesIntegrationTests": 11,
    "PluCodeIntegrationTests": 11,
    "StaffTimeIntegrationTests": 11,
    "StoreAgentIntegrationTests": 11,
    "AdminAlertIntegrationTests": 10,
    "MeatPurchaseIntegrationTests": 10,
    "PriceCalculationIntegrationTests": 10,
    "ProductImportIntegrationTests": 10,
    "StaffScheduleIntegrationTests": 10,
    "DeliveryIntakeIntegrationTests": 9,
    "BakeryCheckIntegrationTests": 8,
    "CadTopIntegrationTests": 8,
    "ChatEncryptionIntegrationTests": 8,
    "LeafletIntegrationTests": 8,
    "PluCardIntegrationTests": 8,
    "PortalIntegrationTests": 8,
    "PriceOpportunityIntegrationTests": 8,
    "AdminMonitorIntegrationTests": 7,
    "AdminPanelIntegrationTests": 7,
    "BackupIntegrationTests": 7,
    "ErrorDispatchIntegrationTests": 7,
    "MercalysSupplierIntegrationTests": 7,
    "SupplierOfferIntegrationTests": 7,
}


def shards(total: int) -> list[list[str]]:
    files = {file for name in NAMES for file in TESTS.rglob(name)}
    classes = sorted(files, key=lambda file: (-WEIGHTS.get(file.stem, DEFAULT_WEIGHT), file.as_posix()))
    result: list[list[str]] = [[] for _ in range(total)]
    loads = [0] * total
    for file in classes:
        lightest = loads.index(min(loads))
        result[lightest].append(file.relative_to(TESTS).as_posix())
        loads[lightest] += WEIGHTS.get(file.stem, DEFAULT_WEIGHT)
    return result


if __name__ == "__main__":
    index, count = int(sys.argv[1]), int(sys.argv[2])
    if not 1 <= index <= count:
        sys.exit(f"Część {index} poza zakresem 1-{count}")
    print("\n".join(sorted(shards(count)[index - 1])))
