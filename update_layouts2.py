import os

directory = 'app/src/main/res/layout'
for filename in os.listdir(directory):
    if not filename.startswith('page_'): continue
    filepath = os.path.join(directory, filename)
    with open(filepath, 'r', encoding='utf-8') as f:
        content = f.read()
    
    # We want to find the tvGlobalHud block and add constraintEnd_toEndOf if missing
    hud_index = content.find('id="@+id/tvGlobalHud"')
    if hud_index != -1:
        if 'app:layout_constraintEnd_toEndOf' not in content[hud_index:]:
            new_content = content.replace(
                'app:layout_constraintBottom_toBottomOf="parent"',
                'app:layout_constraintBottom_toBottomOf="parent"\n        app:layout_constraintEnd_toEndOf="parent"'
            )
            with open(filepath, 'w', encoding='utf-8') as f:
                f.write(new_content)
