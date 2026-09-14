import os

files = [
    r"C:\Users\JandL\code\AutoScope OBD\app\src\main\res\layout\page_digital_garage.xml",
    r"C:\Users\JandL\code\AutoScope OBD\app\src\main\res\layout\page_engine_vitals.xml",
    r"C:\Users\JandL\code\AutoScope OBD\app\src\main\res\layout\page_advanced_diag.xml"
]

for file_path in files:
    with open(file_path, "r", encoding="utf-8") as f:
        content = f.read()
    
    content = content.replace('android:textSize="18sp"', 'android:textSize="16sp"')
    
    with open(file_path, "w", encoding="utf-8") as f:
        f.write(content)
