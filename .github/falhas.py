"""Escreve no log e na página da execução quais testes falharam e por quê."""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

found = 0
for report in Path(sys.argv[1]).rglob("*.xml"):
    for case in ET.parse(report).getroot().iter("testcase"):
        for problem in [*case.findall("failure"), *case.findall("error")]:
            found += 1
            name = f"{case.get('classname', '').split('.')[-1]}.{case.get('name')}"
            text = (problem.text or problem.get("message") or "sem detalhes").strip()
            print(f"--- {name}\n{text}\n")
            # Primeira linha mais os pontos do nosso código: é o que aparece sem abrir o log.
            lines = text.splitlines()
            short = lines[:3] + [line.strip() for line in lines[3:] if "lucasrennok" in line][:4]
            message = "\n".join(short).replace("%", "%25").replace("\r", "").replace("\n", "%0A")
            print(f"::error title={name}::{message}")
if not found:
    print("Nenhum teste com falha no relatório: o emulador ou a compilação pode ter parado antes.")
