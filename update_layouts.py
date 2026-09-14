import os
import re

directory = 'app/src/main/res/layout'
for filename in os.listdir(directory):
    if not filename.startswith('page_'): continue
    filepath = os.path.join(directory, filename)
    with open(filepath, 'r', encoding='utf-8') as f:
        content = f.read()
    
    if 'id="@+id/tvGlobalHud"' in content:
        # The exact text usually is:
        #         app:layout_constraintTop_toTopOf="parent"
        #         app:layout_constraintStart_toStartOf="parent"
        #         android:layout_marginTop="16dp"
        
        # we can replace top with bottom and marginTop with marginBottom
        new_content = re.sub(
            r'app:layout_constraintTop_toTopOf="parent"\s*app:layout_constraintStart_toStartOf="parent"\s*android:layout_marginTop="16dp"',
            'app:layout_constraintBottom_toBottomOf="parent"\n        app:layout_constraintStart_toStartOf="parent"\n        android:layout_marginBottom="16dp"',
            content
        )
        with open(filepath, 'w', encoding='utf-8') as f:
            f.write(new_content)
