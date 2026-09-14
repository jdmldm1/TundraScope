import os

directory = 'app/src/main/res/layout'
for filename in os.listdir(directory):
    if not filename.startswith('page_'): continue
    filepath = os.path.join(directory, filename)
    with open(filepath, 'r', encoding='utf-8') as f:
        content = f.read()
    
    new_content = content.replace(
        'app:layout_constraintEnd_toEndOf="parent"\n        app:layout_constraintStart_toStartOf="parent" app:layout_constraintEnd_toEndOf="parent"',
        'app:layout_constraintStart_toStartOf="parent" app:layout_constraintEnd_toEndOf="parent"'
    )
    if new_content != content:
        with open(filepath, 'w', encoding='utf-8') as f:
            f.write(new_content)
