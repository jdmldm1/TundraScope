import os

files = [
    r"C:\Users\JandL\code\AutoScope OBD\app\src\main\res\layout\page_digital_garage.xml",
    r"C:\Users\JandL\code\AutoScope OBD\app\src\main\res\layout\page_engine_vitals.xml",
    r"C:\Users\JandL\code\AutoScope OBD\app\src\main\res\layout\page_advanced_diag.xml"
]

for file_path in files:
    with open(file_path, "r", encoding="utf-8") as f:
        content = f.read()
    
    # replace padding
    content = content.replace('android:padding="16dp"', 'android:paddingStart="16dp"\n    android:paddingEnd="16dp"\n    android:paddingBottom="16dp"\n    android:paddingTop="0dp"')
    
    # replace title text size
    # Assuming it's the tvPageTitle that has 18sp
    # Let's just blindly replace 18sp with 16sp for tvPageTitle if we can, or just replace all 18sp since it's likely just the title
    
    with open(file_path, "w", encoding="utf-8") as f:
        f.write(content)
