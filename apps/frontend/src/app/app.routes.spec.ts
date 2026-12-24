import { UrlSegment } from '@angular/router';
import { approvalsMatcher } from './app.routes';

function segments(path: string): UrlSegment[] {
  return path.split('/').map((part) => new UrlSegment(part, {}));
}

describe('approvalsMatcher', () => {
  it('takes the list and one week, and gives the week as the id', () => {
    expect(approvalsMatcher(segments('approvals'))).toEqual({ consumed: segments('approvals') });
    const week = approvalsMatcher(segments('approvals/abc'));
    expect(week?.consumed.map((s) => s.path)).toEqual(['approvals', 'abc']);
    expect(week?.posParams?.['id'].path).toBe('abc');
  });

  it('takes nothing else', () => {
    expect(approvalsMatcher(segments('approvalsx'))).toBeNull();
    expect(approvalsMatcher(segments('week/approvals'))).toBeNull();
    expect(approvalsMatcher(segments('approvals/abc/def'))).toBeNull();
  });
});
